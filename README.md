# Grafalinux System Monitor

Customizable live dashboards of your Linux PC's sensors on an Android phone.

* `app/` - the Android app (plain Java, no third-party libraries, Android 5.0+).
* `desktop/` - **Grafalinux Desktop Server**: a small Python program for the PC with a settings page in
  the browser (start/stop, port, update interval, trusted devices, autostart).
* `agent/` - **linmon-agent**: the Python engine that reads the sensors. The desktop server uses it, and it
  can also run alone.

Version: **v0.5.7 Beta** (app) - Desktop Server 0.3.1 - Agent 0.4.1 - License: GPLv3.
Traffic is plain HTTP with a token: use it on a trusted home network only.

---------------------------------------------------------------------------------------------------

## Step-by-step setup

### 1. Get the APK (no Android Studio needed)
1. Create a GitHub repository and upload the contents of this folder (keep the folder structure).
2. Open the **Actions** tab. The "Build APK" workflow starts by itself; wait for the green check.
3. Open the finished run, download **Grafalinux-debug-apk** from *Artifacts*, unzip it, and copy
   `app-debug.apk` to the phone.
4. On the phone, open the APK and allow "install from this source" when asked.

### 2. Update the app later (keeps your dashboards)
Upload the new files to the repository and install the new `app-debug.apk` over the old app.
Since v0.5.0 every build is signed with the same key (`app/grafalinux.keystore`), so Android treats it as an
update and keeps your servers and dashboards. **Never delete or replace that keystore file.**
* If you upgrade from a version older than 0.5.0, uninstall the old app **one last time** (the old builds
  were signed with a random key). From 0.5.0 onward this is no longer needed.
* Some releases remove files. If the release contains a `DELETE_LIST.txt` with entries, run the
  **Remove obsolete files** workflow (Actions tab > Run workflow) after uploading, or delete those files on
  GitHub by hand.

### 3. Install the desktop server on the PC (no root needed)
Requirements: Linux, Python 3.8 or newer (`python3 --version`). Nothing else.

    cd desktop
    ./install.sh
    grafalinux-desktop            # opens the settings page in your browser

If the command is not found, add `~/.local/bin` to your PATH, or use `~/.local/bin/grafalinux-desktop`.
Later, `grafalinux-desktop --open` opens the settings page again (also from the app menu entry).

### 4. First start
1. The settings page shows the PC's address (for example `192.168.1.23:8787`) and a device called
   **My phone** with its token. Press **Copy** next to the token.
2. Start at login: Startup card > tick "Start automatically when I log in" > Apply. It can be switched off
   the same way.

### 5. Connect the phone
1. Phone and PC must be on the same Wi-Fi.
2. In the app: menu > Servers > Add server > **Find servers on my network** > pick your PC.
   (If nothing is found, type the PC's address and port by hand.)
3. Paste the token and save. Add a widget (Edit mode > +) and pick a sensor.

### 6. Firewall (only if you use one)
Many distros have no firewall enabled. Check with `sudo ufw status` (Ubuntu / Debian / Mint) or
`sudo firewall-cmd --state` (Fedora). If it is active, allow your home network only
(replace the network with yours):

    sudo ufw allow from 192.168.1.0/24 to any port 8787 proto tcp
    sudo ufw allow from 192.168.1.0/24 to any port 8788 proto udp

* TCP 8787 (or your chosen port) carries the data. UDP 8788 is only used by "Find servers".
* Do not forward these ports on your router. For use away from home, use a VPN (WireGuard, Tailscale).

---------------------------------------------------------------------------------------------------

## What needs to be installed

| What | Needed for | How to install |
|---|---|---|
| Python 3.8+ | everything on the PC | already on almost every distro (`sudo apt install python3`, `sudo dnf install python3`, `sudo pacman -S python`) |
| `nvidia-smi` | NVIDIA GPU data | comes with the NVIDIA driver, nothing extra |
| (AMD / Intel GPU) | GPU data | read from the kernel (`/sys`), nothing extra |
| `mangohud` | game FPS counter (optional) | package manager (`sudo apt install mangohud`, `sudo dnf install mangohud`, `sudo pacman -S mangohud`) or, without sudo, the Flatpak: `flatpak install --user flathub org.freedesktop.Platform.VulkanLayer.MangoHud` |
| `pystray` + `pillow` | optional tray icon | `pip install --user pystray pillow` (KDE/GNOME also need AppIndicator support); not needed, the settings page works without it |

Reading the normal sensors (CPU, RAM, disks, network, temperatures, fans, voltages) needs **no root and no
extra packages**. Anything that would need root is listed as such in the release notes.

---------------------------------------------------------------------------------------------------

## Status (v0.5.3 Beta)

* Servers (manual add / edit / remove / find on network), categorised sensor browser, this phone's battery.
* Several dashboards with a default; grid with padding; drag-and-drop, resize, undo/redo, lock, duplicate widget.
* Widgets: number, gauge, bar, line, area, donut / pie, text, clock; icons; stacked bars and rings.
* Panel styles: soft cards (default) or Grafana (header, sparkline, threshold bands, gradient / LCD bars,
  legend table), global or per widget. Sharp or rounded corners, global or per widget.
* Threshold colours, battery thresholds (low is bad, default 30 / 15), backgrounds, units, fullscreen, rotation.
* Experimental: wake the screen when USB power connects, or by checking the PC every few seconds.
* **New in 0.5.0:** updates now install over the old app; the widget editor only shows the options that
  matter for the chosen widget type and panel style; Clock and Text widgets work without any sensor;
  battery thresholds sit above the reset button.

* **New in 0.5.1:** swipe left / right on the main screen to move through your dashboards (in the order of the
  Dashboards list; the default one opens at start-up). Swiping from the very left edge still opens the menu.
  Drag the handle on a dashboard card to reorder them. A soft glow shows when there is no more page in a
  direction (left, right, up or down).

* **New in 0.5.3:** sensor **CPU power (package)** (needs a one-time permission, see below), **Game FPS** and **Game frame
  time** through MangoHud, new settings-page cards for both, and a fix for dragging a dashboard to the very bottom of the list.
* **New in 0.5.2:**
  * Share / export: long-press a dashboard in the Dashboards list > **Share / export** (or "Share / export all
    dashboards" at the bottom). You get one line of text (starts with `GRAFALINUX1:`) that you can share to any
    app, copy, or save as a file.
  * Import: Dashboards list > **Import dashboard from text or file**. Paste the text (the app fills it in by
    itself if it is on the clipboard) or open the saved file. Server addresses and tokens are never included;
    imported dashboards use the server of the dashboard you have open. Sensors that the new PC does not have show "--".
  * Settings > Screen > **Dashboard swipe animation**: Slide, Flip, Swivel or Cube. Slide, Swivel and Cube show the
    next dashboard beside the current one while you swipe.
  * Settings: "Keep the screen on" and "Orientation" now sit under "Fullscreen"; the experimental wake options are last.

## Media player widget (new in 0.5.4)
Add widget > style **Media player**. It needs an MPRIS player and `busctl` (part of systemd). The layout follows the
widget size. Player filter and per-device button permission are on the desktop settings page.

**CPU power was removed** for security. If you ever ran `enable-cpu-power.sh`, run
`sudo rm /etc/udev/rules.d/90-grafalinux-rapl.rules` and reboot.

## FPS counter (MangoHud)
Linux has no built-in FPS counter for other programs, so Grafalinux reads the log that **MangoHud** writes.
1. Install MangoHud (see the table above).
2. Open the desktop settings page > **FPS counter** > tick "Send the FPS of the running game to the phone" and press
   **Write the MangoHud logging settings**. This adds a small, clearly marked block to `~/.config/MangoHud/MangoHud.conf`
   (`output_folder`, `autostart_log=1`, `log_interval=500`); **Remove them** takes it out again. No sudo needed.
3. Start your game with MangoHud:
   * **Steam:** game > Properties > Launch options: `mangohud %command%`
   * **Lutris:** game > Configure > Runner options (or System options) > turn on **Enable MangoHud**; or add the
     environment variable `MANGOHUD=1` in System options.
4. On the phone, add the sensors **Game FPS** and **Game frame time** (category "Game"). Outside a game they show 0.

If the phone shows 0 during a game: open the settings page > FPS counter > **Check FPS setup** (or run
`grafalinux-desktop --check-fps` in a terminal while the game runs). It tells you which step is missing.
If MangoHud logs into another folder, the game ignores the global config. Two fixes: put the three lines
(`output_folder=...`, `autostart_log=1`, `log_interval=500`) into the game's own MangoHud config, or in Lutris open the
game > Configure > System options > Environment variables and add
`MANGOHUD_CONFIG` = `output_folder=/run/user/<your user id>/grafalinux-mangohud,autostart_log=1,log_interval=500`
(the exact folder is shown on the settings page; use `id -u` to see your user id).

Testing MangoHud on its own (no game needed): `sudo pacman -S vulkan-tools` (or your distro's `vulkan-tools` / `mesa-utils`
package), then `mangohud vkcube`. A spinning cube with the MangoHud overlay should appear, and the phone should show its FPS.
If that works but a game does not, the problem is MangoHud with that game (Wine / Proton, or the game's graphics API),
not Grafalinux. MangoHud uses the first config file it finds and Wine games look for `wine-<exe name>.conf` first, so
"Write the MangoHud logging settings" also adds the block to every per-game config in `~/.config/MangoHud/`.

Notes: the log folder is private to your user and cleared when you log out; logs older than a day are deleted.
A game with its own MangoHud config file (`~/.config/MangoHud/wine-<game>.conf`) ignores the global file, so put the same
three lines there. Flatpak versions of Steam or Lutris cannot see the log folder by default; give them access with
`flatpak override --user --filesystem=xdg-run/grafalinux-mangohud <app id>`.

## Android widgets (new in 0.5.5)
Add widget > style **Android widget** > **Choose Android widget**, then approve it if Android asks. Move and resize it
like any other widget. In edit mode it shows as a placeholder. Widgets are tied to the phone: after importing a layout
elsewhere, pick them again. Sideways swipes still change dashboards, so swipeable widgets may not swipe.

## Media player options (0.5.6)
Edit the widget to switch each part and button on or off (shuffle and repeat start off) and to pick the background.
Long text scrolls. Drag the progress bar to seek (needs "Media control" and a player that allows seeking).
