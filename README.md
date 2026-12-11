# Grafalinux System Monitor

Customizable live dashboards of your Linux PC's sensors on an Android phone.

* `app/` - the Android app (plain Java, no third-party libraries, Android 5.0+).
* `desktop/` - **Grafalinux Desktop Server**: a small Python program for the PC with a settings page in
  the browser (start/stop, port, update interval, trusted devices, autostart).
* `agent/` - **linmon-agent**: the Python engine that reads the sensors. The desktop server uses it, and it
  can also run alone.

Version: **v0.5.2 Beta** (app) - Desktop Server 0.1.1 - Agent 0.2.0 - License: GPLv3.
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
| `pystray` + `pillow` | optional tray icon | `pip install --user pystray pillow` (KDE/GNOME also need AppIndicator support); not needed, the settings page works without it |

Reading the normal sensors (CPU, RAM, disks, network, temperatures, fans, voltages) needs **no root and no
extra packages**. Anything that would need root is listed as such in the release notes.

---------------------------------------------------------------------------------------------------

## Status (v0.5.2 Beta)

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

## Roadmap
* 0.5.3: CPU power (watts, with an optional one-time permission rule), FPS counter (MangoHud).
* 0.5.4: media player (MPRIS) widget.
* 0.5.5: Android widgets (calendar, weather, ...) inside a dashboard.
