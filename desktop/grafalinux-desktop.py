#!/usr/bin/env python3
"""Grafalinux Desktop Server: start/stop the stats server, set port and interval, manage trusted
devices (one token each), and start it automatically. Python 3.8+, standard library only.

The settings page lives at http://127.0.0.1:8790 (this computer only). A tray icon is shown when the
optional packages `pystray` and `Pillow` are installed; without them the page is simply opened in
your browser. The monitoring itself is done by linmon-agent.py, which has to sit next to this file
(or in ../agent).
"""
import argparse
import hmac
import http.client
import importlib.util
import json
import os
import secrets
import shlex
import shutil
import signal
import socket
import subprocess
import sys
import threading
import time
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

VERSION = "0.3.0"
HERE = os.path.dirname(os.path.abspath(__file__))
CONF_DIR = os.path.join(os.environ.get("XDG_CONFIG_HOME") or os.path.expanduser("~/.config"), "grafalinux")
CONF_FILE = os.path.join(CONF_DIR, "config.json")
KEY_FILE = os.path.join(CONF_DIR, "admin.key")
UNIT_NAME = "grafalinux.service"
UNIT_FILE = os.path.join(os.path.expanduser("~/.config/systemd/user"), UNIT_NAME)
TRAY_FILE = os.path.join(os.environ.get("XDG_CONFIG_HOME") or os.path.expanduser("~/.config"),
                         "autostart", "grafalinux-tray.desktop")
XDG_FILE = os.path.join(os.environ.get("XDG_CONFIG_HOME") or os.path.expanduser("~/.config"),
                        "autostart", "grafalinux.desktop")
INTERVALS = [0.5, 1.0, 2.0, 5.0]
MANGO_CONF = os.path.join(os.environ.get("XDG_CONFIG_HOME") or os.path.expanduser("~/.config"),
                          "MangoHud", "MangoHud.conf")
MANGO_BEGIN = "# >>> grafalinux (managed block: remove it from the Grafalinux settings page) >>>"
MANGO_END = "# <<< grafalinux <<<"


def fps_dir():
    """Private folder (no spaces) that MangoHud logs into and the agent reads from."""
    base = os.environ.get("XDG_RUNTIME_DIR")
    if base and os.path.isdir(base):
        return os.path.join(base, "grafalinux-mangohud")
    return "/tmp/grafalinux-mangohud-%d" % os.getuid()


def mango_conf_files():
    """The global MangoHud.conf plus every per-game config next to it (wine-Cemu.conf, Game.conf, ...)."""
    d = os.path.dirname(MANGO_CONF)
    out = [MANGO_CONF]
    try:
        for name in sorted(os.listdir(d)):
            p = os.path.join(d, name)
            if name.endswith(".conf") and p != MANGO_CONF and os.path.isfile(p):
                out.append(p)
    except OSError:
        pass
    return out


def _has_block(path):
    try:
        with open(path) as f:
            return MANGO_BEGIN in f.read()
    except OSError:
        return False


def mango_conf_state():
    """(block written in the global file?, other output_folder lines that could clash)"""
    try:
        with open(MANGO_CONF) as f:
            text = f.read()
    except OSError:
        return False, False
    inside, other = False, False
    for line in text.splitlines():
        if line.strip() == MANGO_BEGIN:
            inside = True
        elif line.strip() == MANGO_END:
            inside = False
        elif not inside and line.strip().startswith(("output_folder", "autostart_log")):
            other = True
    return MANGO_BEGIN in text, other


def _apply_block(path, remove):
    try:
        with open(path) as f:
            lines = f.read().splitlines()
    except OSError:
        lines = []
    out, inside = [], False
    for line in lines:                      # drop an old managed block
        if line.strip() == MANGO_BEGIN:
            inside = True
        elif line.strip() == MANGO_END:
            inside = False
        elif not inside:
            out.append(line)
    while out and not out[-1].strip():
        out.pop()
    if not remove:
        out += ["", MANGO_BEGIN, "output_folder=" + fps_dir(), "autostart_log=1", "log_interval=500",
                "log_duration=0", MANGO_END]
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w") as f:
        f.write("\n".join(out).lstrip("\n") + "\n")


def mango_conf_write(remove=False):
    """MangoHud uses the first config it finds, so the block goes into the global file and into every
    per-game file that already exists (a per-game file would otherwise hide the global one)."""
    files = mango_conf_files()
    if remove:
        files = [p for p in files if _has_block(p)]
    for p in files:
        _apply_block(p, remove)


def _mangohud_processes():
    """Running programs that have MangoHud loaded (looks at /proc, your own processes only)."""
    found = {}
    for pid in os.listdir("/proc"):
        if not pid.isdigit():
            continue
        try:
            with open("/proc/%s/maps" % pid) as f:
                if "mangohud" not in f.read().lower():
                    continue
            with open("/proc/%s/comm" % pid) as f:
                name = f.read().strip()
        except OSError:
            continue
        found[name] = found.get(name, 0) + 1
    return found


def _proc_details(pid):
    """What a MangoHud-loaded process uses: graphics library and the MangoHud-related environment."""
    d = {"vulkan": False, "gl": False, "libs": set(), "env": {}}
    try:
        with open("/proc/%s/maps" % pid) as f:
            for line in f:
                low = line.lower()
                if "libvulkan" in low:
                    d["vulkan"] = True
                if "libgl.so" in low or "libglx" in low or "libegl" in low or "opengl32" in low:
                    d["gl"] = True
                if "mangohud" in low:
                    d["libs"].add(os.path.basename(line.split()[-1]))
        with open("/proc/%s/environ" % pid, "rb") as f:
            for item in f.read().split(b"\0"):
                k, _, v = item.decode("utf-8", "ignore").partition("=")
                if k.startswith("MANGOHUD") or k in ("DISABLE_MANGOHUD", "VK_INSTANCE_LAYERS", "LD_PRELOAD"):
                    d["env"][k] = v
    except OSError:
        pass
    return d


def _mangohud_pids():
    out = {}
    for pid in os.listdir("/proc"):
        if pid.isdigit():
            try:
                with open("/proc/%s/maps" % pid) as f:
                    if "mangohud" not in f.read().lower():
                        continue
                with open("/proc/%s/comm" % pid) as f:
                    out[pid] = f.read().strip()
            except OSError:
                continue
    return out


def fps_report(cfg, server=None):
    """Walks the whole FPS chain and says where it breaks. Returns [(level, text)], level ok / bad / info."""
    rep = []

    def add(level, text):
        rep.append((level, text))

    c = cfg.data
    folder = fps_dir()
    now = time.time()
    add("ok" if c.get("fps") else "bad",
        "FPS option is on." if c.get("fps") else "FPS option is OFF: tick it in the FPS card, then check again.")
    if server is not None:
        add("ok" if server.running else "bad", "Server is running." if server.running else "Server is stopped.")
    add("ok" if shutil.which("mangohud") else "info",
        "MangoHud program found." if shutil.which("mangohud")
        else "No 'mangohud' command in PATH. That is fine if Lutris or a Flatpak brings its own copy.")
    confs = mango_conf_files()
    others = [p for p in confs if p != MANGO_CONF]
    if others:
        names = ", ".join(os.path.basename(p) + (" (has our block)" if _has_block(p) else " (WITHOUT our block)")
                          for p in others)
        add("info", "Per-game MangoHud configs found: %s. MangoHud uses the first matching file, so a per-game file "
                    "hides the global one. 'Write the MangoHud logging settings' adds the block to all of them." % names)
    written, clash = mango_conf_state()
    add("ok" if written else "bad",
        ("Grafalinux block found in %s." % MANGO_CONF) if written
        else "The MangoHud logging block is NOT written. Press 'Write the MangoHud logging settings'.")
    if clash:
        add("bad", "MangoHud.conf has other output_folder / autostart_log lines outside the Grafalinux block.")
    add("ok" if os.path.isdir(folder) else "bad",
        ("Log folder exists: " + folder) if os.path.isdir(folder)
        else "Log folder is missing: " + folder + " (start the server with the FPS option on)")

    pids = _mangohud_pids()
    procs = {}
    for name in pids.values():
        procs[name] = procs.get(name, 0) + 1
    if procs:
        add("ok", "MangoHud is loaded in: " + ", ".join(sorted(procs)))
        shown = 0
        for pid, name in pids.items():           # the processes that actually draw something
            det = _proc_details(pid)
            if not (det["vulkan"] or det["gl"]) or shown >= 2:
                continue
            shown += 1
            api = "Vulkan" if det["vulkan"] else "OpenGL"
            add("info", "%s uses %s. MangoHud libraries: %s" % (name, api, ", ".join(sorted(det["libs"])) or "?"))
            for k, v in sorted(det["env"].items()):
                add("info", "   %s=%s" % (k, v[:120]))
        if not shown:
            add("bad", "None of those programs uses a graphics library (Vulkan / OpenGL) yet, so MangoHud has nothing to draw on.")
    else:
        add("info", "No running program with MangoHud loaded was seen (they may run inside a container, which is fine "
                    "if the log below shows up).")

    def csvs(d):
        out = []
        try:
            for e in os.scandir(d):
                if e.name.endswith(".csv") and not e.name.endswith("_summary.csv") and e.is_file():
                    out.append((e.stat().st_mtime, e.name, e.stat().st_size))
        except OSError:
            pass
        return sorted(out, reverse=True)

    mine = csvs(folder)
    if mine:
        mt, name, size = mine[0]
        age = int(now - mt)
        add("ok" if age <= 8 else "bad", "Newest log: %s (%d bytes, updated %d s ago)." % (name, size, age))
        try:
            with open(os.path.join(folder, name), "r", errors="ignore") as f:
                head = [f.readline().strip() for _ in range(5)]
            cols = [h for h in head if "fps" in h.lower().split(",") and "frametime" in h.lower().split(",")]
            add("ok" if cols else "bad",
                "Found the fps / frametime columns." if cols else "Could not find an 'fps,frametime,...' header line in the log.")
        except OSError:
            pass
    else:
        add("bad", "The log folder is empty: MangoHud has not written any log there.")

    # logs that MangoHud wrote somewhere else: the game is not using our settings
    elsewhere = []
    home = os.path.expanduser("~")
    for d in (home, "/tmp/MangoHud", "/tmp", home + "/mangologs", home + "/.local/share/goverlay",
              home + "/Documents", home + "/Downloads"):
        for mt, name, size in csvs(d):
            if now - mt < 3600 and ("_20" in name):
                elsewhere.append("%s/%s (%d s ago)" % (d, name, int(now - mt)))
    if elsewhere and not mine:
        add("bad", "MangoHud IS logging, but somewhere else: " + "; ".join(elsewhere[:3]))

    # what it means (a fresh log in our folder is proof enough that everything works)
    fresh = bool(mine) and now - mine[0][0] <= 8
    if not c.get("fps") or not written:
        add("info", "NEXT STEP: finish the two FPS settings above (tick the box, write the settings), restart the game.")
    elif fresh:
        add("info", "The chain works: MangoHud is logging into the right folder. If the phone still shows 0, stop and start "
                    "the server once and reopen the sensors on the phone.")
    elif mine:
        add("info", "A log exists but is not being updated: the game closed or stopped logging. Start the game again.")
    elif elsewhere:
        add("info", "NEXT STEP: the game uses a different MangoHud config (a per-game .conf, a Flatpak, or MANGOHUD_CONFIG). "
                    "Put output_folder=%s, autostart_log=1 and log_interval=500 into that config, or set them with "
                    "MANGOHUD_CONFIG in the game's environment variables." % folder)
    elif not procs:
        add("info", "NEXT STEP: MangoHud is not loaded in any running game. Check that the game really starts with MangoHud "
                    "(you should see its overlay in the game), then check again while the game runs.")
    else:
        add("info", "NEXT STEP: MangoHud is loaded but writes no log. If the game also shows no MangoHud overlay, MangoHud is "
                    "not hooking the game's graphics (some Wine / Proton setups, or the game's other graphics API). "
                    "Test MangoHud alone with:  mangohud vkcube   (then run this check again while it is open). "
                    "If the overlay and the log work there, the Grafalinux side is fine and the problem is MangoHud + that game.")
    return rep



# --------------------------------------------------------------------------
# the agent (does the actual monitoring)
# --------------------------------------------------------------------------
def load_agent():
    for p in (os.path.join(HERE, "linmon-agent.py"), os.path.join(HERE, "..", "agent", "linmon-agent.py")):
        if os.path.isfile(p):
            spec = importlib.util.spec_from_file_location("linmon_agent", p)
            mod = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(mod)
            return mod
    sys.exit("linmon-agent.py not found next to grafalinux-desktop.py")


# --------------------------------------------------------------------------
# config (contains the tokens, so it is private to your user)
# --------------------------------------------------------------------------
class Config:
    DEFAULTS = {"enabled": True, "port": 8787, "interval": 1.0, "discovery": True,
                "admin_port": 8790, "fps": False, "media_filter": "", "devices": []}

    def __init__(self):
        self.lock = threading.RLock()
        self.data = json.loads(json.dumps(self.DEFAULTS))
        try:
            with open(CONF_FILE) as f:
                self.data.update(json.load(f))
        except (OSError, ValueError):
            pass

    def save(self):
        with self.lock:
            os.makedirs(CONF_DIR, mode=0o700, exist_ok=True)
            tmp = CONF_FILE + ".tmp"
            fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
            with os.fdopen(fd, "w") as f:
                json.dump(self.data, f, indent=1)
            os.replace(tmp, CONF_FILE)

    def add_device(self, name):
        d = {"id": secrets.token_hex(4), "name": name[:40], "token": secrets.token_urlsafe(18),
             "created": int(time.time()), "last_seen": 0, "last_ip": ""}
        with self.lock:
            self.data["devices"].append(d)
            self.save()
        return d


def admin_key():
    try:
        with open(KEY_FILE) as f:
            k = f.read().strip()
            if k:
                return k
    except OSError:
        pass
    os.makedirs(CONF_DIR, mode=0o700, exist_ok=True)
    k = secrets.token_urlsafe(24)
    fd = os.open(KEY_FILE, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write(k)
    return k


# --------------------------------------------------------------------------
# the server (start / stop the agent in this process)
# --------------------------------------------------------------------------
class Server:
    def __init__(self, agent, cfg):
        self.agent = agent
        self.cfg = cfg
        self.lock = threading.RLock()
        self.running = False
        self.error = ""
        self.sampler = None
        self.httpd = None
        self.disc_stop = None
        self.seen = {}      # device id -> (time, ip), live only

    def start(self):
        with self.lock:
            if self.running:
                return
            self.error = ""
            c = self.cfg.data
            folder = None
            if c.get("fps"):
                folder = fps_dir()
                os.makedirs(folder, mode=0o700, exist_ok=True)
            sampler = self.agent.Sampler(max(0.2, float(c["interval"])), folder)
            sampler.media.filter = c.get("media_filter", "")
            sampler.info = sampler.build_info()
            try:
                httpd = self.agent.ThreadingHTTPServer(("0.0.0.0", int(c["port"])),
                                                       self.agent.make_handler(sampler, "", False, auth=self.auth,
                                                       control=self.may_control))
            except OSError as e:
                self.error = "Cannot use port %s: %s" % (c["port"], e.strerror or e)
                raise
            sampler.start()
            threading.Thread(target=httpd.serve_forever, daemon=True, name="stats-http").start()
            self.disc_stop = threading.Event()
            if c.get("discovery", True):
                threading.Thread(target=self.agent.discovery_loop, daemon=True, name="discovery",
                                 args=(int(c["port"]), self.agent.DISCOVERY_PORT, self.disc_stop)).start()
            self.sampler, self.httpd = sampler, httpd
            self.running = True

    def stop(self):
        with self.lock:
            if not self.running:
                return
            self.running = False
            try:
                self.httpd.shutdown()
                self.httpd.server_close()
            except Exception:
                pass
            self.sampler.stop()
            self.disc_stop.set()
            self.cfg.save()

    def restart(self):
        self.stop()
        time.sleep(0.2)
        self.start()

    def may_control(self, token):
        return any(d.get("media_control") and hmac.compare_digest(token.encode(), d["token"].encode())
                   for d in list(self.cfg.data["devices"]))

    def auth(self, supplied, ip):
        if not self.running or not supplied:
            return False
        sb = supplied.encode()
        found = None
        for d in list(self.cfg.data["devices"]):       # compare with all, no early exit
            if hmac.compare_digest(sb, d["token"].encode()):
                found = d
        if found is None:
            return False
        now = time.time()
        self.seen[found["id"]] = (now, ip)
        if now - found.get("last_seen", 0) > 60:
            found["last_seen"], found["last_ip"] = int(now), ip
            try:
                self.cfg.save()
            except OSError:
                pass
        return True


# --------------------------------------------------------------------------
# start automatically (systemd user service, or an XDG autostart entry)
# --------------------------------------------------------------------------
def _run(cmd):
    try:
        return subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, universal_newlines=True,
                              timeout=15)
    except Exception as e:
        class R:
            returncode, stdout, stderr = 1, "", str(e)
        return R()


def have_systemd():
    return bool(shutil.which("systemctl")) and _run(["systemctl", "--user", "show-environment"]).returncode == 0


def exec_line():
    return "%s %s --background" % (shlex.quote(sys.executable), shlex.quote(os.path.abspath(__file__)))


def linger_on():
    return os.path.exists("/var/lib/systemd/linger/" + (os.environ.get("USER") or ""))


def autostart_state():
    sd = have_systemd()
    if sd:
        enabled = _run(["systemctl", "--user", "is-enabled", UNIT_NAME]).stdout.strip() == "enabled"
    else:
        enabled = os.path.exists(XDG_FILE)
    return {"method": "systemd" if sd else "xdg", "enabled": enabled, "boot": sd and linger_on(),
            "boot_possible": sd, "tray": os.path.exists(TRAY_FILE), "tray_possible": tray_available()}


def tray_available():
    return (importlib.util.find_spec("pystray") is not None) and (importlib.util.find_spec("PIL") is not None)


def set_tray_autostart(enable):
    if enable:
        os.makedirs(os.path.dirname(TRAY_FILE), exist_ok=True)
        with open(TRAY_FILE, "w") as f:
            f.write("[Desktop Entry]\nType=Application\nName=Grafalinux tray icon\n"
                    "Exec=%s %s --tray\nX-GNOME-Autostart-enabled=true\n"
                    % (shlex.quote(sys.executable), shlex.quote(os.path.abspath(__file__))))
    else:
        try:
            os.remove(TRAY_FILE)
        except OSError:
            pass


def set_autostart(enable, boot):
    """Returns an error message, or "" when everything worked."""
    errors = []
    if have_systemd():
        if enable:
            os.makedirs(os.path.dirname(UNIT_FILE), exist_ok=True)
            with open(UNIT_FILE, "w") as f:
                f.write("[Unit]\nDescription=Grafalinux Desktop Server (system stats for the phone app)\n"
                        "After=network-online.target\nWants=network-online.target\n\n[Service]\n"
                        "Environment=PYTHONUNBUFFERED=1\nExecStart=%s\nRestart=on-failure\nRestartSec=3\n\n"
                        "[Install]\nWantedBy=default.target\n" % exec_line())
            _run(["systemctl", "--user", "daemon-reload"])
            r = _run(["systemctl", "--user", "enable", UNIT_NAME])
            if r.returncode:
                errors.append(r.stderr.strip() or "systemctl enable failed")
        else:
            r = _run(["systemctl", "--user", "disable", UNIT_NAME])
            if r.returncode:
                errors.append(r.stderr.strip() or "systemctl disable failed")
        want_boot = enable and boot
        if want_boot != linger_on():
            r = _run(["loginctl", "enable-linger" if want_boot else "disable-linger"])
            if r.returncode:
                errors.append("Start-before-login: " + (r.stderr.strip() or "loginctl failed"))
    else:
        if enable:
            os.makedirs(os.path.dirname(XDG_FILE), exist_ok=True)
            with open(XDG_FILE, "w") as f:
                f.write("[Desktop Entry]\nType=Application\nName=Grafalinux Desktop Server\n"
                        "Exec=%s\nX-GNOME-Autostart-enabled=true\n" % exec_line())
        else:
            try:
                os.remove(XDG_FILE)
            except OSError:
                pass
    return "; ".join(errors)


# --------------------------------------------------------------------------
# settings page (127.0.0.1 only, needs the admin key)
# --------------------------------------------------------------------------
def local_ips():
    ips = []
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("10.255.255.255", 1))
        ips.append(s.getsockname()[0])
        s.close()
    except OSError:
        pass
    try:
        for ai in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            ip = ai[4][0]
            if ip not in ips and not ip.startswith("127."):
                ips.append(ip)
    except OSError:
        pass
    return ips


class Manager:
    def __init__(self, agent, cfg):
        self.agent, self.cfg = agent, cfg
        self.server = Server(agent, cfg)
        self.key = admin_key()
        self.quit_ev = threading.Event()
        self.tray = None

    def url(self):
        return "http://127.0.0.1:%d/?key=%s" % (self.cfg.data["admin_port"], self.key)

    def state(self):
        c = self.cfg.data
        now = time.time()
        devs = []
        for d in c["devices"]:
            seen = self.server.seen.get(d["id"])
            ts, ip = (seen if seen else (d.get("last_seen", 0), d.get("last_ip", "")))
            devs.append({"id": d["id"], "name": d["name"], "token": d["token"], "media_control": bool(d.get("media_control")),
                         "ago": int(now - ts) if ts else None, "ip": ip})
        return {"version": VERSION, "running": self.server.running, "error": self.server.error,
                "port": c["port"], "interval": c["interval"], "discovery": c["discovery"],
                "intervals": INTERVALS, "ips": local_ips(), "hostname": socket.gethostname(),
                "devices": devs, "autostart": autostart_state(), "discovery_port": self.agent.DISCOVERY_PORT,
                "media_filter": c.get("media_filter", ""),
                "fps": self.fps_state()}

    def fps_state(self):
        c = self.cfg.data
        written, other = mango_conf_state()
        live = {}
        sp = self.server.sampler
        if self.server.running and c.get("fps") and sp is not None and sp.fps is not None:
            try:
                live = sp.fps.sample(time.time()) or {}
            except Exception:
                live = {}
        return {"enabled": bool(c.get("fps")), "dir": fps_dir(), "mangohud": bool(shutil.which("mangohud")),
                "conf": written, "conf_clash": other, "conf_path": MANGO_CONF,
                "active": bool(live.get("active")), "game": live.get("game", ""),
                "fps": live.get("fps", 0)}

    def act(self, path, body):
        c = self.cfg.data
        if path == "/api/server":
            a = body.get("action")
            try:
                if a == "start":
                    c["enabled"] = True
                    self.cfg.save()
                    self.server.start()
                elif a == "stop":
                    c["enabled"] = False
                    self.cfg.save()
                    self.server.stop()
                elif a == "restart":
                    self.server.restart()
            except OSError:
                pass
            return {}
        if path == "/api/config":
            try:
                port = int(body.get("port"))
                interval = float(body.get("interval"))
            except (TypeError, ValueError):
                return {"error": "Port and interval must be numbers."}
            if not 1024 <= port <= 65535:
                return {"error": "Port must be between 1024 and 65535."}
            if port in (c["admin_port"], self.agent.DISCOVERY_PORT):
                return {"error": "That port is used by Grafalinux itself."}
            if not 0.2 <= interval <= 60:
                return {"error": "Interval must be between 0.2 and 60 seconds."}
            c["port"], c["interval"], c["discovery"] = port, interval, bool(body.get("discovery"))
            self.cfg.save()
            if self.server.running:
                try:
                    self.server.restart()
                except OSError:
                    pass
            return {}
        if path == "/api/device":
            a = body.get("action")
            if a == "add":
                name = str(body.get("name", "")).strip()
                if not name:
                    return {"error": "Give the device a name."}
                self.cfg.add_device(name)
            elif a in ("remove", "regen"):
                for d in list(c["devices"]):
                    if d["id"] == body.get("id"):
                        if a == "remove":
                            c["devices"].remove(d)
                        else:
                            d["token"] = secrets.token_urlsafe(18)
                self.cfg.save()
            return {}
        if path == "/api/media":
            if "filter" in body:
                c["media_filter"] = str(body["filter"])[:200]
                if self.server.sampler:
                    self.server.sampler.media.filter = c["media_filter"]
            for d in c["devices"]:
                if d["id"] == body.get("id"):
                    d["media_control"] = bool(body.get("control"))
            self.cfg.save()
            return {}
        if path == "/api/autostart":
            err = set_autostart(bool(body.get("enable")), bool(body.get("boot")))
            try:
                set_tray_autostart(bool(body.get("tray")))
            except OSError as e:
                err = (err + "; " if err else "") + str(e)
            return {"error": err} if err else {}
        if path == "/api/fps":
            a = body.get("action")
            try:
                if a in ("enable", "disable"):
                    c["fps"] = a == "enable"
                    self.cfg.save()
                    if self.server.running:
                        self.server.restart()
                elif a == "check":
                    return {"report": fps_report(self.cfg, self.server)}
                elif a == "conf_write":
                    mango_conf_write(False)
                elif a == "conf_remove":
                    mango_conf_write(True)
            except OSError as e:
                return {"error": str(e)}
            return {}
        if path == "/api/quit":
            self.quit_ev.set()
            return {}
        return {"error": "unknown action"}


def make_admin_handler(mgr):
    port = mgr.cfg.data["admin_port"]
    hosts = ("127.0.0.1:%d" % port, "localhost:%d" % port)

    class H(BaseHTTPRequestHandler):
        server_version = "grafalinux-desktop/" + VERSION

        def log_message(self, *a):
            pass

        def _send(self, code, body, ctype="application/json", extra=None):
            if isinstance(body, str):
                body = body.encode()
            self.send_response(code)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            for k, v in (extra or {}).items():
                self.send_header(k, v)
            self.end_headers()
            self.wfile.write(body)

        def _cookie_ok(self):
            for part in self.headers.get("Cookie", "").split(";"):
                k, _, v = part.strip().partition("=")
                if k == "gk" and hmac.compare_digest(v.encode(), mgr.key.encode()):
                    return True
            return False

        def _safe(self):
            if self.headers.get("Host", "") not in hosts:       # blocks DNS-rebinding tricks
                self._send(403, "bad host", "text/plain")
                return False
            return True

        def do_GET(self):
            if not self._safe():
                return
            u = urlparse(self.path)
            q = parse_qs(u.query)
            if "key" in q and hmac.compare_digest(q["key"][0].encode(), mgr.key.encode()):
                return self._send(302, "", "text/plain", {
                    "Location": "/", "Set-Cookie": "gk=%s; Path=/; HttpOnly; SameSite=Strict" % mgr.key})
            if not self._cookie_ok():
                return self._send(403, "Open the settings page with the tray icon, or run: "
                                       "grafalinux-desktop --open", "text/plain")
            if u.path == "/":
                return self._send(200, PAGE, "text/html; charset=utf-8")
            if u.path == "/api/state":
                return self._send(200, json.dumps(mgr.state()))
            self._send(404, "{}")

        def do_POST(self):
            if not self._safe() or not self._cookie_ok():
                return self._send(403, "{}")
            origin = self.headers.get("Origin")
            if origin and origin.replace("http://", "") not in hosts:
                return self._send(403, "{}")
            if not self.headers.get("Content-Type", "").startswith("application/json"):
                return self._send(415, "{}")
            try:
                n = min(int(self.headers.get("Content-Length", "0")), 4096)
                body = json.loads(self.rfile.read(n) or b"{}")
                if not isinstance(body, dict):
                    raise ValueError
            except ValueError:
                return self._send(400, "{}")
            self._send(200, json.dumps(mgr.act(urlparse(self.path).path, body)))

    return H


PAGE = r"""<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>Grafalinux Desktop Server</title>
<style>
:root{color-scheme:dark}
body{margin:0;background:#111214;color:#d8d9da;font:15px system-ui,sans-serif}
main{max-width:760px;margin:0 auto;padding:18px}
h1{font-size:20px;margin:6px 0 14px}h2{font-size:14px;margin:0 0 10px;color:#9aa;text-transform:uppercase;letter-spacing:.05em}
.card{background:#181b1f;border:1px solid #2c3037;border-radius:4px;padding:14px;margin-bottom:12px}
button{background:#2a2f36;color:#d8d9da;border:1px solid #3a404a;border-radius:3px;padding:6px 12px;font:inherit;cursor:pointer}
button:hover{background:#343a43}button.pri{background:#2d6a3e;border-color:#3b8a52}button.bad{color:#ff7b7b}
input,select{background:#0e1012;color:#d8d9da;border:1px solid #3a404a;border-radius:3px;padding:6px;font:inherit}
input[type=number]{width:90px}.row{display:flex;gap:10px;align-items:center;flex-wrap:wrap;margin:6px 0}
.pill{display:inline-block;padding:2px 10px;border-radius:10px;font-size:13px}.on{background:#2d6a3e}.off{background:#5a2a2a}
table{width:100%;border-collapse:collapse}td{padding:6px 4px;border-top:1px solid #2c3037;vertical-align:middle}
.mono{font-family:ui-monospace,monospace;font-size:13px}.dim{color:#8e8e99;font-size:13px}.err{color:#ff7b7b}
</style></head><body><main>
<h1>Grafalinux Desktop Server <span class="dim" id="ver"></span></h1>
<div class="card"><h2>Server</h2>
 <div class="row"><span class="pill" id="pill"></span><button id="toggle"></button><span class="err" id="srvErr"></span></div>
 <div class="dim" id="conn"></div></div>
<div class="card"><h2>Settings</h2>
 <div class="row"><label>Port <input type="number" id="port" min="1024" max="65535"></label>
 <label>Update every <select id="interval"></select></label></div>
 <div class="row"><label><input type="checkbox" id="disc"> Let the phone find this PC automatically (UDP <span id="dport"></span>)</label></div>
 <div class="row"><button class="pri" id="save">Save</button><span class="dim">Saving restarts the server.</span><span class="err" id="cfgErr"></span></div>
 <div class="dim">A shorter interval means fresher numbers but a little more CPU here and more Wi-Fi traffic and battery use on the phone. 1 second is a good default.</div></div>
<div class="card"><h2>Trusted devices</h2>
 <div class="dim">Each device has its own token. Type it into the phone app. Removing a device cuts it off immediately.</div>
 <table id="devs"></table>
 <div class="row"><input id="newName" placeholder="Device name, e.g. My phone" maxlength="40"><button class="pri" id="add">Add device</button><span class="err" id="devErr"></span></div></div>
<div class="card"><h2>Media player</h2>
 <div class="row"><input id="mf" placeholder="e.g. firefox, spotify" size="30"><button id="mfSave">Save filter</button></div>
 <div class="dim">Comma separated. Empty = any player. "firefox" matches anything playing in Firefox. Trusted devices can see what is playing.
 The buttons work only for devices with "Media control" ticked above. Traffic is plain HTTP, so allow it on a trusted network only.</div></div>
<div class="card"><h2>FPS counter (MangoHud)</h2>
 <div class="row"><label><input type="checkbox" id="fpsOn"> Send the FPS of the running game to the phone</label></div>
 <div class="dim" id="fpsInfo"></div>
 <div class="row"><button id="fpsConf">Write the MangoHud logging settings</button><button id="fpsConfOff">Remove them</button><button id="fpsCheck">Check FPS setup</button><span class="err" id="fpsErr"></span></div>
 <pre id="fpsReport" class="mono" style="white-space:pre-wrap;margin:8px 0 0"></pre>
 <div class="dim">Needs MangoHud (install it with your package manager, or as a Flatpak) and a game started with MangoHud:
 in Steam use the launch option <span class="mono">mangohud %command%</span>; in Lutris turn on the MangoHud option for the game
 (or add the variable <span class="mono">MANGOHUD=1</span>). The FPS sensors then appear in the phone's sensor list under "Game".</div></div>
<div class="card"><h2>Startup</h2>
 <div class="row"><label><input type="checkbox" id="auto"> Start automatically when I log in</label></div>
 <div class="row"><label><input type="checkbox" id="boot"> Also start at boot, before I log in (needs systemd)</label></div>
 <div class="row"><label><input type="checkbox" id="tray"> Show the tray icon when I log in (needs <span class="mono">pystray</span> and <span class="mono">pillow</span>)</label></div>
 <div class="row"><button id="applyAuto">Apply</button><span class="dim" id="autoInfo"></span><span class="err" id="autoErr"></span></div></div>
<div class="card"><div class="row"><button class="bad" id="quit">Quit Grafalinux Desktop Server</button>
<span class="dim">The firewall must allow the port above (TCP) and UDP 8788 for discovery.</span></div></div>
</main><script>
var S=null;
function $(i){return document.getElementById(i)}
function post(p,b){return fetch(p,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(b||{})}).then(function(r){return r.json()})}
function ago(s){if(s===null)return'never connected';if(s<10)return'just now';if(s<90)return s+' s ago';if(s<5400)return Math.round(s/60)+' min ago';if(s<172800)return Math.round(s/3600)+' h ago';return Math.round(s/86400)+' days ago'}
function el(t,txt,cls){var e=document.createElement(t);if(txt!==undefined)e.textContent=txt;if(cls)e.className=cls;return e}
function render(s,full){
 S=s;renderExtras(s);$('ver').textContent='v'+s.version;
 var p=$('pill');p.textContent=s.running?'Running':'Stopped';p.className='pill '+(s.running?'on':'off');
 $('toggle').textContent=s.running?'Stop server':'Start server';$('srvErr').textContent=s.error;
 $('conn').textContent=s.running?('Connect the phone to: '+s.ips.map(function(i){return i+':'+s.port}).join('  or  ')+'   ('+s.hostname+')'):'';
 $('dport').textContent=s.discovery_port;
 var t=$('devs');t.innerHTML='';
 s.devices.forEach(function(d){var r=el('tr'),a=el('td',d.name),b=el('td'),c=el('td',ago(d.ago)+(d.ip?' ('+d.ip+')':''),'dim'),x=el('td');
  var tok=el('span','\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022','mono'),shown=false;
  var sh=el('button','Show');sh.onclick=function(){shown=!shown;tok.textContent=shown?d.token:'\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022';sh.textContent=shown?'Hide':'Show'};
  var cp=el('button','Copy');cp.onclick=function(){navigator.clipboard.writeText(d.token);cp.textContent='Copied';setTimeout(function(){cp.textContent='Copy'},1200)};
  b.appendChild(tok);b.appendChild(document.createTextNode(' '));b.appendChild(sh);b.appendChild(document.createTextNode(' '));b.appendChild(cp);
  var rg=el('button','New token');rg.onclick=function(){if(confirm('Create a new token for "'+d.name+'"? The old one stops working.'))post('/api/device',{action:'regen',id:d.id}).then(load)};
  var rm=el('button','Remove','bad');rm.onclick=function(){if(confirm('Remove "'+d.name+'"?'))post('/api/device',{action:'remove',id:d.id}).then(load)};
  x.appendChild(rg);x.appendChild(document.createTextNode(' '));x.appendChild(rm);
  var ml=el('label',' Media control','dim'),mc=el('input');mc.type='checkbox';mc.checked=d.media_control;ml.prepend(mc);
  mc.onchange=function(){post('/api/media',{id:d.id,control:mc.checked}).then(function(){load()})};a.appendChild(el('br'));a.appendChild(ml);
  r.appendChild(a);r.appendChild(b);r.appendChild(c);r.appendChild(x);t.appendChild(r)});
 if(!s.devices.length){var r=el('tr'),c=el('td','No devices: nobody can connect. Add one below.','err');r.appendChild(c);t.appendChild(r)}
 if(full){$('port').value=s.port;$('disc').checked=s.discovery;var iv=$('interval');iv.innerHTML='';
  s.intervals.forEach(function(v){var o=el('option',v+' s');o.value=v;iv.appendChild(o)});
  if(s.intervals.indexOf(s.interval)<0){var o=el('option',s.interval+' s');o.value=s.interval;iv.appendChild(o)}
  iv.value=s.interval;
  $('auto').checked=s.autostart.enabled;$('boot').checked=s.autostart.boot;$('boot').disabled=!s.autostart.boot_possible;$('tray').checked=s.autostart.tray;$('tray').disabled=!s.autostart.tray_possible;
  $('autoInfo').textContent=s.autostart.method==='systemd'?'Uses a systemd user service.':'Uses an autostart entry.'}}
function load(full){return fetch('/api/state').then(function(r){return r.json()}).then(function(s){render(s,full!==false&&!S||full===true)})}
function renderExtras(s){
 if(document.activeElement!==$('mf'))$('mf').value=s.media_filter;
 var f=s.fps;$('fpsOn').checked=f.enabled;
 var i=[];
 i.push(f.mangohud?'MangoHud found.':'MangoHud was not found in PATH (a Flatpak install is not detected).');
 i.push(f.conf?'Logging settings are written to '+f.conf_path+'.':'Logging settings are not written yet.');
 if(f.conf_clash)i.push('Warning: your MangoHud.conf already has its own output_folder or autostart_log lines outside the Grafalinux block, they may clash.');
 if(f.enabled)i.push(f.active?('Now: '+f.game+' at '+Math.round(f.fps)+' FPS.'):'No game is logging right now.');
 $('fpsInfo').textContent=i.join(' ')}
$('fpsOn').onchange=function(){post('/api/fps',{action:this.checked?'enable':'disable'}).then(function(){load()})};
$('fpsConf').onclick=function(){post('/api/fps',{action:'conf_write'}).then(function(r){$('fpsErr').textContent=r.error||'';load()})};
$('fpsCheck').onclick=function(){$('fpsReport').textContent='Checking...';post('/api/fps',{action:'check'}).then(function(r){
 $('fpsReport').textContent=(r.report||[]).map(function(x){return (x[0]==='ok'?'[ok]  ':x[0]==='bad'?'[!!]  ':'      ')+x[1]}).join('\n')})};
$('fpsConfOff').onclick=function(){post('/api/fps',{action:'conf_remove'}).then(function(r){$('fpsErr').textContent=r.error||'';load()})};
$('mfSave').onclick=function(){post('/api/media',{filter:$('mf').value}).then(function(){load()})};
$('toggle').onclick=function(){post('/api/server',{action:S.running?'stop':'start'}).then(function(){load()})};
$('save').onclick=function(){post('/api/config',{port:$('port').value,interval:$('interval').value,discovery:$('disc').checked}).then(function(r){$('cfgErr').textContent=r.error||'';load(true)})};
$('add').onclick=function(){post('/api/device',{action:'add',name:$('newName').value}).then(function(r){$('devErr').textContent=r.error||'';if(!r.error)$('newName').value='';load()})};
$('applyAuto').onclick=function(){post('/api/autostart',{enable:$('auto').checked,boot:$('boot').checked,tray:$('tray').checked}).then(function(r){$('autoErr').textContent=r.error||'';load(true)})};
$('quit').onclick=function(){if(confirm('Quit? The phone will stop receiving data.'))post('/api/quit').then(function(){document.body.textContent='Stopped. You can close this tab.'})};
load(true);setInterval(function(){load(false)},3000);
</script></body></html>"""


# --------------------------------------------------------------------------
# tray icon (optional)
# --------------------------------------------------------------------------
def show_tray(is_running, toggle, open_page, quit_cb, stop_ev, refresh=None, quit_label="Quit"):
    """Shows a tray icon (pystray + Pillow). Blocks until stop_ev is set. Returns an error text or ""."""
    try:
        import pystray
        from PIL import Image, ImageDraw
        img = Image.new("RGBA", (64, 64), (24, 27, 31, 255))
        d = ImageDraw.Draw(img)
        for i, h in enumerate((22, 40, 30, 50)):
            d.rectangle([8 + i * 13, 58 - h, 17 + i * 13, 58], fill=(115, 191, 105, 255))
        menu = pystray.Menu(
            pystray.MenuItem("Open settings", lambda i, m: open_page(), default=True),
            pystray.MenuItem(lambda item: "Stop server" if is_running() else "Start server",
                             lambda i, m: toggle()),
            pystray.MenuItem(quit_label, lambda i, m: quit_cb()))
        icon = pystray.Icon("grafalinux", img, "Grafalinux Desktop Server", menu)

        def watch():
            last = None
            while not stop_ev.wait(2):
                if refresh:
                    refresh()
                cur = is_running()
                if cur != last:
                    last = cur
                    try:
                        icon.update_menu()
                    except Exception:
                        pass
            icon.stop()

        threading.Thread(target=watch, daemon=True).start()
        icon.run()
        return ""
    except Exception as e:
        return "%s: %s" % (type(e).__name__, e)


def run_tray(mgr):
    """Tray icon inside the main process (when started by hand). Returns False when not possible."""
    def toggle():
        try:
            if mgr.server.running:
                mgr.cfg.data["enabled"] = False
                mgr.cfg.save()
                mgr.server.stop()
            else:
                mgr.cfg.data["enabled"] = True
                mgr.cfg.save()
                mgr.server.start()
        except OSError:
            pass

    err = show_tray(lambda: mgr.server.running, toggle, lambda: webbrowser.open(mgr.url()),
                    mgr.quit_ev.set, mgr.quit_ev)
    if err:
        print("No tray icon (%s). The settings page still works." % err, flush=True)
    return not err


def run_tray_client(cfg):
    """Tray-only mode (--tray): attaches to the server that is already running in the background."""
    port = cfg.data["admin_port"]
    key = admin_key()
    state = {"running": False}
    stop_ev = threading.Event()

    def call(method, path, body=None):
        c = http.client.HTTPConnection("127.0.0.1", port, timeout=3)
        try:
            c.request(method, path, json.dumps(body) if body is not None else None,
                      {"Cookie": "gk=" + key, "Content-Type": "application/json"})
            r = c.getresponse()
            return json.loads(r.read() or b"{}")
        finally:
            c.close()

    def refresh():
        try:
            state["running"] = bool(call("GET", "/api/state").get("running"))
        except Exception:
            state["running"] = False

    def toggle():
        try:
            call("POST", "/api/server", {"action": "stop" if state["running"] else "start"})
        except Exception:      # background server not running: start one
            subprocess.Popen([sys.executable, os.path.abspath(__file__), "--background"],
                             start_new_session=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        refresh()

    def open_page():
        webbrowser.open("http://127.0.0.1:%d/?key=%s" % (port, key))

    for sig in (signal.SIGINT, signal.SIGTERM):
        signal.signal(sig, lambda *a: stop_ev.set())
    refresh()
    err = show_tray(lambda: state["running"], toggle, open_page, stop_ev.set, stop_ev,
                    refresh=refresh, quit_label="Remove tray icon (server keeps running)")
    if err:
        print("Tray icon not available: %s\nInstall the optional packages with: pip install --user pystray pillow"
              % err, flush=True)
    return not err


# --------------------------------------------------------------------------
def main():
    ap = argparse.ArgumentParser(description="Grafalinux Desktop Server")
    ap.add_argument("--background", action="store_true", help="no tray icon, do not open the browser")
    ap.add_argument("--open", action="store_true", help="open the settings page of the running instance")
    ap.add_argument("--no-tray", action="store_true")
    ap.add_argument("--check-fps", action="store_true", help="check the MangoHud / FPS setup and exit")
    ap.add_argument("--tray", action="store_true",
                    help="only show the tray icon for the server that is already running in the background")
    ap.add_argument("--admin-port", type=int, help="port of the settings page (default 8790)")
    args = ap.parse_args()

    cfg = Config()
    if args.admin_port:
        cfg.data["admin_port"] = args.admin_port
    if args.check_fps:
        for level, text in fps_report(cfg):
            print({"ok": "[ok]  ", "bad": "[!!]  "}.get(level, "      ") + text)
        return
    if args.tray:
        sys.exit(0 if run_tray_client(cfg) else 1)
    mgr_key = admin_key()
    admin_port = cfg.data["admin_port"]
    url = "http://127.0.0.1:%d/?key=%s" % (admin_port, mgr_key)

    # already running? just open the page
    try:
        socket.create_connection(("127.0.0.1", admin_port), timeout=0.5).close()
        print("Grafalinux Desktop Server is already running.")
        if not args.background:
            webbrowser.open(url)
        return
    except OSError:
        if args.open:
            sys.exit("Grafalinux Desktop Server is not running.")

    agent = load_agent()
    mgr = Manager(agent, cfg)
    if not cfg.data["devices"]:
        d = cfg.add_device("My phone")
        print("First start: created device \"My phone\" with token %s" % d["token"], flush=True)
    if cfg.data.get("enabled", True):
        try:
            mgr.server.start()
        except OSError as e:
            print("Server not started: %s" % (mgr.server.error or e), flush=True)

    try:
        admin = ThreadingHTTPServer(("127.0.0.1", admin_port), make_admin_handler(mgr))
    except OSError as e:
        sys.exit("Cannot open the settings page on port %d: %s" % (admin_port, e))
    admin.daemon_threads = True
    threading.Thread(target=admin.serve_forever, daemon=True, name="admin").start()
    print("Grafalinux Desktop Server %s. Settings: %s" % (VERSION, url), flush=True)

    for sig in (signal.SIGINT, signal.SIGTERM):
        signal.signal(sig, lambda *a: mgr.quit_ev.set())

    tray_ok = False
    if not args.background and not args.no_tray:
        tray_ok = run_tray(mgr)
    if not args.background and not tray_ok:
        webbrowser.open(url)
    mgr.quit_ev.wait()
    mgr.server.stop()
    admin.shutdown()


if __name__ == "__main__":
    main()
