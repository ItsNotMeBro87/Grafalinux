package org.grafalinux.monitor;

import android.app.AlertDialog;
import android.text.InputType;
import android.content.ClipboardManager;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Builders for every screen except the dashboard itself. */
final class Screens {
    private Screens() {}

    private interface IntCb {
        void on(int v);
    }

    // ------------------------------------------------------------------
    // small helpers
    // ------------------------------------------------------------------
    private static void changed(MainActivity a) {
        a.store.saveSettings();
        a.dv.invalidate();
    }

    /** The installed app's own version, e.g. "v0.5.7 Beta". */
    private static String appVersion(MainActivity a) {
        try {
            return "v" + a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName.replace("-beta", " Beta");
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return "unknown";
        }
    }

    private static CheckBox check(MainActivity a, String label, boolean value,
                                  CompoundButton.OnCheckedChangeListener l) {
        CheckBox cb = new CheckBox(a);
        cb.setText(label);
        cb.setTextColor(Ui.TEXT);
        cb.setChecked(value);
        cb.setOnCheckedChangeListener(l);
        return cb;
    }

    private static View labeled(MainActivity a, String label, View right) {
        LinearLayout row = Ui.hbox(a);
        row.setPadding(0, Ui.dp(a, 6), 0, Ui.dp(a, 6));
        row.addView(Ui.text(a, label, 15, Ui.TEXT), new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        row.addView(right);
        return row;
    }

    private static TextView choice(final MainActivity a, final String title, final String[] items,
                                   int current, final IntCb cb) {
        final TextView b = Ui.button(a, items[Math.max(0, Math.min(items.length - 1, current))], null);
        b.setOnClickListener(v -> Ui.dialog(a).setTitle(title).setItems(items, (dlg, which) -> {
            b.setText(items[which]);
            cb.on(which);
        }).show());
        return b;
    }

    private static String serverName(MainActivity a) {
        Model.Server s = a.serverById(a.dash.serverId);
        return s == null ? "(none)" : s.name;
    }

    // ------------------------------------------------------------------
    // Servers
    // ------------------------------------------------------------------
    static Screen servers(final MainActivity a) {
        final Screen sc = new Screen();
        final LinearLayout body = Ui.vbox(a);
        sc.root = Ui.scaffold(a, "Servers", v -> a.pop(), body);
        final Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            body.removeAllViews();
            List<Model.Server> list = a.store.servers();
            if (list.isEmpty()) {
                body.addView(Ui.text(a, "No servers yet. Tap \"Add server\" and enter the IP address "
                        + "of the PC that runs linmon-agent.", 14, Ui.SUB));
            }
            for (final Model.Server s : list) {
                LinearLayout card = Ui.card(a);
                card.addView(Ui.text(a, s.name, 16, Ui.TEXT));
                String sub = s.host + ":" + s.port
                        + (s.id.equals(a.dash.serverId) ? "   \u2022 used by the dashboard" : "");
                card.addView(Ui.text(a, sub, 12, Ui.SUB));
                card.setOnClickListener(v -> a.push(browse(a, s)));
                card.setOnLongClickListener(v -> {
                    serverMenu(a, s, refresh[0]);
                    return true;
                });
                Ui.add(body, card, 8);
            }
            Ui.add(body, Ui.button(a, "+ Add server", v -> serverDialog(a, null, refresh[0])), 16);
            body.addView(Ui.text(a, "Tap a server to see its sensors. Long-press to remove it "
                    + "or use it for the dashboard.", 12, Ui.SUB));
        };
        refresh[0].run();
        return sc;
    }

    private static void serverMenu(final MainActivity a, final Model.Server s, final Runnable done) {
        Ui.dialog(a).setTitle(s.name)
                .setItems(new CharSequence[]{"Edit", "Use for the dashboard", "Remove"}, (dlg, which) -> {
                    if (which == 0) {
                        serverDialog(a, s, done);
                    } else if (which == 1) {
                        a.dash.serverId = s.id;
                        a.onDashChanged();
                        done.run();
                    } else {
                        Ui.dialog(a).setTitle("Remove server?")
                                .setMessage("You can add it again later.")
                                .setPositiveButton("Remove", (d2, w2) -> {
                                    List<Model.Server> l = a.store.servers();
                                    for (int i = l.size() - 1; i >= 0; i--) {
                                        if (l.get(i).id.equals(s.id)) l.remove(i);
                                    }
                                    a.store.saveServers(l);
                                    if (s.id.equals(a.dash.serverId)) {
                                        a.dash.serverId = l.isEmpty() ? "" : l.get(0).id;
                                        a.onDashChanged();
                                    }
                                    done.run();
                                })
                                .setNegativeButton("Cancel", null).show();
                    }
                }).show();
    }

    private static void saveServer(MainActivity a, Model.Server s) {
        List<Model.Server> list = a.store.servers();
        boolean found = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(s.id)) {
                list.set(i, s);
                found = true;
            }
        }
        if (!found) list.add(s);
        a.store.saveServers(list);
        if (a.dash.serverId.length() == 0) {
            a.dash.serverId = s.id;
            a.onDashChanged();
        }
        a.updatePolling();
    }

    private static void serverDialog(final MainActivity a, final Model.Server existing, final Runnable done) {
        LinearLayout box = Ui.vbox(a);
        box.setPadding(Ui.dp(a, 20), Ui.dp(a, 8), Ui.dp(a, 20), 0);
        final EditText name = Ui.edit(a, "Name (e.g. my PC)", existing == null ? "" : existing.name,
                InputType.TYPE_CLASS_TEXT);
        final EditText host = Ui.edit(a, "IP address or hostname", existing == null ? "" : existing.host,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        final EditText port = Ui.edit(a, "Port", existing == null ? "8787" : String.valueOf(existing.port),
                InputType.TYPE_CLASS_NUMBER);
        final EditText token = Ui.edit(a, "Token (if the agent uses one)", existing == null ? "" : existing.token,
                InputType.TYPE_CLASS_TEXT);
        box.addView(Ui.button(a, "Find servers on my network", v -> {
            Toast.makeText(a, "Searching...", Toast.LENGTH_SHORT).show();
            Discovery.scan(found -> {
                if (found.isEmpty()) {
                    Toast.makeText(a, "No server found. Is the agent running (v0.2 or newer) and are the phone "
                            + "and PC on the same Wi-Fi? UDP port " + Discovery.PORT + " must be allowed.",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                CharSequence[] items = new CharSequence[found.size()];
                for (int i = 0; i < items.length; i++) {
                    items[i] = found.get(i).name + "  (" + found.get(i).host + ":" + found.get(i).port + ")";
                }
                Ui.dialog(a).setTitle("Servers found").setItems(items, (dd, which) -> {
                    Discovery.Found f = found.get(which);
                    host.setText(f.host);
                    port.setText(String.valueOf(f.port));
                    if (name.getText().toString().trim().length() == 0) name.setText(f.name);
                    token.requestFocus();
                }).setNegativeButton("Cancel", null).show();
            });
        }));
        box.addView(name);
        box.addView(host);
        box.addView(port);
        box.addView(token);

        final AlertDialog dlg = Ui.dialog(a).setTitle(existing == null ? "Add server" : "Edit server").setView(box)
                .setPositiveButton("Test & save", null)
                .setNegativeButton("Cancel", null).create();
        dlg.show();
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            final Model.Server s = new Model.Server();
            if (existing != null) s.id = existing.id;
            s.host = host.getText().toString().trim();
            s.name = name.getText().toString().trim();
            s.token = token.getText().toString().trim();
            try {
                s.port = Integer.parseInt(port.getText().toString().trim());
            } catch (NumberFormatException e) {
                s.port = 8787;
            }
            if (s.host.length() == 0) {
                Ui.toast(a, "Enter the IP address of the PC");
                return;
            }
            Ui.toast(a, "Connecting\u2026");
            new Thread(() -> {
                String err = null;
                String hn = "";
                try {
                    JSONObject j = Poller.getJson(s.url("/api/v1/info"), s.token);
                    hn = j.optString("hostname", "");
                } catch (Exception e) {
                    err = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                }
                final String fe = err;
                final String fh = hn;
                a.runOnUiThread(() -> {
                    if (fe == null) {
                        if (s.name.length() == 0) s.name = fh.length() > 0 ? fh : s.host;
                        saveServer(a, s);
                        dlg.dismiss();
                        done.run();
                        Ui.toast(a, "Connected to " + s.name);
                    } else {
                        Ui.dialog(a).setTitle("Could not connect")
                                .setMessage(fe + "\n\nSave this server anyway?")
                                .setPositiveButton("Save anyway", (d2, w2) -> {
                                    if (s.name.length() == 0) s.name = s.host;
                                    saveServer(a, s);
                                    dlg.dismiss();
                                    done.run();
                                })
                                .setNegativeButton("Back", null).show();
                    }
                });
            }).start();
        });
    }

    // ------------------------------------------------------------------
    // Sensor browser for one server
    // ------------------------------------------------------------------
    static Screen browse(final MainActivity a, final Model.Server srv) {
        final SensorList list = new SensorList(a, null);
        final Screen sc = new Screen() {
            @Override
            void onData(Sensors.Table t) {
                list.update(t, a.store.settings.tempF);
            }

            @Override
            void onError(String m) {
                if (a.latest == null) list.showMessage("Cannot reach " + srv.name + ": " + m);
            }

            @Override
            Model.Server pollServer() {
                return srv;
            }

            @Override
            boolean needsData() {
                return true;
            }
        };
        sc.root = Ui.scaffoldView(a, srv.name + " \u2013 sensors", v -> a.pop(), list);
        return sc;
    }

    // ------------------------------------------------------------------
    // Sensor picker (used by the widget editor)
    // ------------------------------------------------------------------
    static Screen picker(final MainActivity a, final SensorList.OnPick cb) {
        final SensorList list = new SensorList(a, s -> {
            cb.pick(s);
            a.pop();
        });
        final Screen sc = new Screen() {
            @Override
            void onData(Sensors.Table t) {
                list.update(t, a.store.settings.tempF);
            }

            @Override
            void onError(String m) {
                if (a.latest == null) list.showMessage("Cannot reach the server: " + m);
            }

            @Override
            boolean needsData() {
                return true;
            }
        };
        sc.root = Ui.scaffoldView(a, "Choose a sensor", v -> a.pop(), list);
        if (a.latest != null) list.update(a.latest, a.store.settings.tempF);
        else if (a.serverById(a.dash.serverId) == null) {
            list.showMessage("No server selected. Add one under Servers first.");
        }
        return sc;
    }

    // ------------------------------------------------------------------
    // Dashboard settings (grid, padding, data source)
    // ------------------------------------------------------------------
    static Screen dashboardSettings(final MainActivity a) {
        final Model.Dashboard dd = a.dash;
        final LinearLayout body = Ui.vbox(a);
        final EditText name = Ui.edit(a, "Dashboard name", dd.name, InputType.TYPE_CLASS_TEXT);
        final Screen sc = new Screen() {
            @Override
            void onClose() {
                dd.name = name.getText().toString().trim();
                if (dd.name.length() == 0) dd.name = "Main";
                dd.fit();
                a.onDashChanged();
            }
        };
        sc.root = Ui.scaffold(a, "Dashboard", v -> a.pop(), body);

        body.addView(Ui.header(a, "Name"));
        body.addView(name);

        body.addView(Ui.header(a, "Data source"));
        final TextView srvBtn = Ui.button(a, serverName(a), null);
        srvBtn.setOnClickListener(v -> {
            final List<Model.Server> list = a.store.servers();
            if (list.isEmpty()) {
                Ui.toast(a, "Add a server first (menu \u2192 Servers)");
                return;
            }
            String[] names = new String[list.size()];
            for (int i = 0; i < names.length; i++) names[i] = list.get(i).name;
            Ui.dialog(a).setTitle("Data source").setItems(names, (dlg, which) -> {
                dd.serverId = list.get(which).id;
                srvBtn.setText(list.get(which).name);
            }).show();
        });
        Ui.add(body, srvBtn, 4);

        body.addView(Ui.header(a, "Grid"));
        body.addView(Ui.stepper(a, "Columns", new Ui.Range() {
            public int min() { return 1; }
            public int max() { return Model.MAX_COLS; }
            public int get() { return dd.cols; }
            public void set(int v) { dd.cols = v; dd.fit(); }
        }));
        body.addView(Ui.stepper(a, "Rows", new Ui.Range() {
            public int min() { return dd.minRows(); }
            public int max() { return Model.MAX_ROWS; }
            public int get() { return dd.rows; }
            public void set(int v) { dd.rows = v; }
        }));
        body.addView(Ui.stepper(a, "Padding between cells (dp)", new Ui.Range() {
            public int min() { return 0; }
            public int max() { return Model.MAX_GAP_DP; }
            public int get() { return dd.gap; }
            public void set(int v) { dd.gap = v; }
        }));
        body.addView(check(a, "Remove padding at the outer edge (use the full screen)", !dd.outerPadding,
                (btn, on) -> dd.outerPadding = !on));
        body.addView(Ui.text(a, "Long-press the dashboard to edit it. Cells are square; "
                + "the dashboard scrolls down when it has more rows than fit on the screen.", 12, Ui.SUB));
        return sc;
    }

    // ------------------------------------------------------------------
    // Settings
    // ------------------------------------------------------------------
    static Screen settings(final MainActivity a) {
        final Model.Settings st = a.store.settings;
        final LinearLayout body = Ui.vbox(a);
        final Screen sc = new Screen() {
            @Override
            void onClose() {
                a.store.saveSettings();
                a.applySettings();
            }
        };
        sc.root = Ui.scaffold(a, "Settings", v -> a.pop(), body);

        final Runnable[] build = new Runnable[1];
        build[0] = () -> {
            body.removeAllViews();

            body.addView(Ui.header(a, "Colours (dashboard)"));
            body.addView(Ui.colorRow(a, "Font colour", st.fontColor, Model.WHITE,
                    col -> { st.fontColor = col; changed(a); }));
            body.addView(Ui.colorRow(a, "Label colour", st.labelColor, Model.WHITE,
                    col -> { st.labelColor = col; changed(a); }));
            body.addView(Ui.colorRow(a, "Icon colour", st.iconColor, Model.WHITE,
                    col -> { st.iconColor = col; changed(a); }));

            body.addView(Ui.header(a, "Background"));
            body.addView(labeled(a, "Type", choice(a, "Background type",
                    new String[]{"Solid colour", "Gradient", "Image from this phone"}, st.bgMode,
                    which -> {
                        st.bgMode = which;
                        a.store.saveSettings();
                        a.applySettings();
                        build[0].run();
                    })));
            if (st.bgMode == 0) {
                body.addView(Ui.colorRow(a, "Background colour", st.bgColor, Model.BLACK,
                        col -> { st.bgColor = col; bgChanged(a); }));
            } else if (st.bgMode == 1) {
                body.addView(Ui.colorRow(a, "First colour", st.bgGrad1, 0xFF0F2027,
                        col -> { st.bgGrad1 = col; bgChanged(a); }));
                body.addView(Ui.colorRow(a, "Second colour", st.bgGrad2, 0xFF2C5364,
                        col -> { st.bgGrad2 = col; bgChanged(a); }));
                body.addView(check(a, "Use a third colour", st.bgGrad3On, (btn, on) -> {
                    st.bgGrad3On = on;
                    bgChanged(a);
                    build[0].run();
                }));
                if (st.bgGrad3On) {
                    body.addView(Ui.colorRow(a, "Third colour", st.bgGrad3, 0xFF203A43,
                            col -> { st.bgGrad3 = col; bgChanged(a); }));
                }
                body.addView(labeled(a, "Direction", choice(a, "Gradient direction",
                        new String[]{"Top to bottom", "Left to right", "Diagonal"}, st.bgGradDir,
                        which -> { st.bgGradDir = which; bgChanged(a); })));
            } else {
                Ui.add(body, Ui.button(a, "Choose image\u2026", v -> a.pickBackgroundImage()), 6);
                Ui.add(body, Ui.button(a, "Remove image", v -> {
                    a.removeBackgroundImage();
                    build[0].run();
                }), 6);
                body.addView(Ui.text(a, "Darken the image (keeps widgets readable)", 15, Ui.TEXT));
                final TextView dsv = Ui.text(a, st.bgDim + "%", 14, Ui.SUB);
                SeekBar dsb = new SeekBar(a);
                dsb.setMax(8);
                dsb.setProgress(Math.max(0, Math.min(8, st.bgDim / 10)));
                dsb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                        st.bgDim = p * 10;
                        dsv.setText(st.bgDim + "%");
                        a.applyBackground();
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar s) {
                    }

                    @Override
                    public void onStopTrackingTouch(SeekBar s) {
                        a.store.saveSettings();
                    }
                });
                LinearLayout dr = Ui.hbox(a);
                dr.addView(dsb, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
                dr.addView(dsv, new LinearLayout.LayoutParams(Ui.dp(a, 56), Ui.WRAP));
                body.addView(dr);
                body.addView(Ui.text(a, "The image is scaled to your screen size when you pick it, "
                        + "to keep memory use low.", 12, Ui.SUB));
            }

            body.addView(Ui.header(a, "Panel style"));
            body.addView(labeled(a, "Default panel style", choice(a, "Default panel style", Model.PANEL_NAMES,
                    st.panelStyle, which -> { st.panelStyle = which; changed(a); })));
            body.addView(labeled(a, "Default corners and line ends", choice(a, "Default corners",
                    Model.CORNER_GLOBAL_NAMES, st.rounded ? 1 : 0,
                    which -> { st.rounded = which == 1; changed(a); })));
            body.addView(Ui.text(a, "Grafana: panel header, sparklines, threshold bands, gradient or LCD bars "
                    + "and a legend table. Each widget can override this. In Grafana style a series whose colour "
                    + "is still white uses Grafana's own colours; pick any other colour to keep it.", 12, Ui.SUB));

            body.addView(Ui.header(a, "Threshold colours"));
            body.addView(check(a, "Colour values when they pass a threshold", st.thEnabled,
                    (btn, on) -> { st.thEnabled = on; changed(a); }));
            body.addView(check(a, "Fade gradually towards the warning and critical colours", st.thGradient,
                    (btn, on) -> { st.thGradient = on; changed(a); }));
            body.addView(Ui.colorRow(a, "Warning colour", st.warnColor, 0xFFE5A50A,
                    col -> { st.warnColor = col; changed(a); }));
            body.addView(Ui.colorRow(a, "Critical colour", st.critColor, 0xFFDA4453,
                    col -> { st.critColor = col; changed(a); }));
            for (int i = 0; i < Model.TH_KEYS.length; i++) {
                LinearLayout card = Ui.card(a);
                card.addView(Ui.text(a, Model.TH_NAMES[i], 14, Ui.TEXT));
                card.addView(thresholdRow(a, st, i, false));
                card.addView(thresholdRow(a, st, i, true));
                Ui.add(body, card, 8);
            }
            LinearLayout bat = Ui.card(a);
            bat.addView(Ui.text(a, "Battery level (phone or laptop): low is bad", 14, Ui.TEXT));
            bat.addView(batteryRow(a, st, false));
            bat.addView(batteryRow(a, st, true));
            Ui.add(body, bat, 8);
            Ui.add(body, Ui.button(a, "Reset thresholds to defaults", v -> {
                st.resetThresholds();
                changed(a);
                build[0].run();
            }), 10);
            body.addView(Ui.text(a, "Thresholds only change the colour of values; they are guides "
                    + "and can be turned off above.", 12, Ui.SUB));

            body.addView(Ui.header(a, "Text"));
            body.addView(Ui.text(a, "Label and value text size", 15, Ui.TEXT));
            final TextView tsv = Ui.text(a, st.textScale + "%", 14, Ui.SUB);
            SeekBar tsb = new SeekBar(a);
            tsb.setMax(10);
            tsb.setProgress(Math.max(0, Math.min(10, (st.textScale - 60) / 10)));
            tsb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                    st.textScale = 60 + p * 10;
                    tsv.setText(st.textScale + "%");
                    a.dv.invalidate();
                }

                @Override
                public void onStartTrackingTouch(SeekBar s) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar s) {
                    a.store.saveSettings();
                }
            });
            LinearLayout tr = Ui.hbox(a);
            tr.addView(tsb, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
            tr.addView(tsv, new LinearLayout.LayoutParams(Ui.dp(a, 56), Ui.WRAP));
            body.addView(tr);
            body.addView(check(a, "Show sensor names on widgets (labels you type always show)", st.showNames,
                    (btn, on) -> { st.showNames = on; changed(a); }));
            body.addView(Ui.text(a, "Each widget can override both settings.", 12, Ui.SUB));
            body.addView(check(a, "Show icons", st.showIcons, (btn, on) -> { st.showIcons = on; changed(a); }));
            body.addView(Ui.stepper(a, "Space inside widgets (dp)", new Ui.Range() {
                public int min() { return 0; }
                public int max() { return 16; }
                public int get() { return st.innerPad; }
                public void set(int v) { st.innerPad = v; changed(a); }
            }));

            body.addView(Ui.header(a, "Units"));
            body.addView(labeled(a, "Temperature", choice(a, "Temperature unit",
                    new String[]{"Celsius (\u00B0C)", "Fahrenheit (\u00B0F)"}, st.tempF ? 1 : 0,
                    which -> { st.tempF = which == 1; changed(a); build[0].run(); })));
            body.addView(labeled(a, "Network & disk speed", choice(a, "Network and disk speed",
                    new String[]{"Bytes (KB/s, MB/s)", "Bits (Kb/s, Mb/s)"}, st.rateBits ? 1 : 0,
                    which -> { st.rateBits = which == 1; Sensors.rateBits = st.rateBits; changed(a); })));
            body.addView(labeled(a, "Fan speed", choice(a, "Fan speed",
                    new String[]{"RPM", "Percentage"}, st.fanPercent ? 1 : 0,
                    which -> { st.fanPercent = which == 1; changed(a); })));
            body.addView(Ui.text(a, "Fan percentage = RPM divided by the sensor's maximum "
                    + "(default 3000). Set the real maximum per sensor in the widget editor.", 12, Ui.SUB));

            body.addView(Ui.header(a, "Update interval"));
            final TextView iv = Ui.text(a, "", 14, Ui.SUB);
            iv.setText(String.format(Locale.US, "%.1f s", st.intervalMs / 1000.0));
            SeekBar sb = new SeekBar(a);
            sb.setMax(19);
            sb.setProgress(Math.max(0, Math.min(19, st.intervalMs / 500 - 1)));
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                    st.intervalMs = (p + 1) * 500;
                    iv.setText(String.format(Locale.US, "%.1f s", st.intervalMs / 1000.0));
                }

                @Override
                public void onStartTrackingTouch(SeekBar s) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar s) {
                    a.store.saveSettings();
                    a.applySettings();
                }
            });
            LinearLayout ir = Ui.hbox(a);
            ir.addView(sb, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
            ir.addView(iv, new LinearLayout.LayoutParams(Ui.dp(a, 56), Ui.WRAP));
            body.addView(ir);
            body.addView(Ui.text(a, "Longer intervals use less battery and CPU on the phone.", 12, Ui.SUB));

            body.addView(Ui.header(a, "Screen"));
            body.addView(check(a, "Fullscreen (hide the status and navigation bars)", st.fullscreen, (btn, on) -> {
                st.fullscreen = on;
                a.store.saveSettings();
                a.applySettings();
            }));
            body.addView(check(a, "Keep the screen on", st.keepOn, (btn, on) -> {
                st.keepOn = on;
                a.store.saveSettings();
                a.applySettings();
            }));
            body.addView(labeled(a, "Orientation", choice(a, "Orientation",
                    new String[]{"Automatic", "Portrait", "Landscape"}, st.orientation,
                    which -> {
                        st.orientation = which;
                        a.store.saveSettings();
                        a.applySettings();
                    })));
            body.addView(labeled(a, "Menu button", choice(a, "Menu button",
                    new String[]{"Always visible", "Auto-hide", "Hidden"}, st.menuMode,
                    which -> {
                        st.menuMode = which;
                        a.store.saveSettings();
                        a.applySettings();
                    })));
            body.addView(Ui.text(a, "The menu always opens with a swipe from the left edge, "
                    + "or from the long-press menu.", 12, Ui.SUB));
            body.addView(labeled(a, "Dashboard swipe animation", choice(a, "Dashboard swipe animation",
                    Model.TRANSITION_NAMES, st.transition, which -> {
                        st.transition = which;
                        a.store.saveSettings();
                    })));
            body.addView(Ui.text(a, "Used when you swipe left or right between dashboards. "
                    + "Cube and Slide show the next dashboard beside the current one.", 12, Ui.SUB));

            body.addView(Ui.header(a, "Experimental: wake the screen"));
            body.addView(labeled(a, "Wake mode", choice(a, "Wake the screen",
                    new String[]{"Off", "When USB power connects", "Check the PC every few seconds"}, st.wakeMode,
                    which -> {
                        st.wakeMode = which;
                        a.store.saveSettings();
                        a.applySettings();
                        build[0].run();
                    })));
            if (st.wakeMode == 1) {
                body.addView(warn(a, "Warning: this needs the phone to be powered from the PC's USB port, so "
                        + "it turns on when the PC does. Keeping a phone on constant charge can wear out its "
                        + "battery faster. It works best on Android 5 to 7; newer Android versions limit apps "
                        + "that open themselves."));
            } else if (st.wakeMode == 2) {
                final int[] secs = {15, 30, 60, 120};
                int cur = 1;
                for (int i = 0; i < secs.length; i++) {
                    if (secs[i] == st.wakeInterval) cur = i;
                }
                body.addView(labeled(a, "Check every", choice(a, "Check every",
                        new String[]{"15 seconds", "30 seconds", "60 seconds", "120 seconds"}, cur, which -> {
                            st.wakeInterval = secs[which];
                            a.store.saveSettings();
                            a.applySettings();
                        })));
                body.addView(warn(a, "Warning: this wakes the phone in the background to ask your PC if it "
                        + "is on, which uses battery (shorter intervals use more). Android may delay checks "
                        + "while the phone sleeps unplugged. Open the app once after restarting the phone."));
            }
            if (st.wakeMode != 0) {
                body.addView(Ui.text(a, "While a wake mode is on, the screen stays on only while the PC is "
                        + "reachable; when the PC stops answering, the phone's normal screen timeout applies.",
                        12, Ui.SUB));
            }
        };
        build[0].run();
        return sc;
    }

    /** Battery thresholds: the warning level must stay above the critical level. */
    private static View batteryRow(final MainActivity a, final Model.Settings st, final boolean crit) {
        LinearLayout row = Ui.hbox(a);
        row.addView(Ui.text(a, crit ? "Critical" : "Warning", 13, Ui.SUB),
                new LinearLayout.LayoutParams(Ui.dp(a, 62), Ui.WRAP));
        final TextView val = Ui.text(a, "", 13, Ui.SUB);
        val.setGravity(android.view.Gravity.END);
        final Runnable paint = () -> {
            float v = crit ? st.batCrit : st.batWarn;
            val.setText(String.format(Locale.US, "%.0f%%", v));
            val.setTextColor(st.batWarn <= st.batCrit ? Ui.DANGER : Ui.SUB);
        };
        paint.run();
        SeekBar sb = new SeekBar(a);
        sb.setMax(100);
        sb.setProgress(Math.max(0, Math.min(100, Math.round(crit ? st.batCrit : st.batWarn))));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (crit) st.batCrit = p;
                else st.batWarn = p;
                paint.run();
                a.dv.invalidate();
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                a.store.saveSettings();
            }
        });
        row.addView(sb, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        row.addView(val, new LinearLayout.LayoutParams(Ui.dp(a, 56), Ui.WRAP));
        return row;
    }

    private static View thresholdRow(final MainActivity a, final Model.Settings st, final int idx,
                                     final boolean crit) {
        LinearLayout row = Ui.hbox(a);
        row.addView(Ui.text(a, crit ? "Critical" : "Warning", 13, Ui.SUB),
                new LinearLayout.LayoutParams(Ui.dp(a, 62), Ui.WRAP));
        final boolean pct = Model.TH_PERCENT[idx];
        final int base = pct ? 0 : 20;                 // percent: 0-100, temperature: 20-120 \u00B0C
        final TextView val = Ui.text(a, "", 13, Ui.SUB);
        val.setGravity(android.view.Gravity.END);
        final Runnable paint = () -> {
            float v = crit ? st.thCrit[idx] : st.thWarn[idx];
            val.setText(pct ? String.format(Locale.US, "%.0f%%", v)
                    : Sensors.format(Sensors.Unit.CELSIUS, v, st.tempF));
            val.setTextColor(st.thWarn[idx] >= st.thCrit[idx] ? Ui.DANGER : Ui.SUB);
        };
        paint.run();
        SeekBar sb = new SeekBar(a);
        sb.setMax(100);
        sb.setProgress(Math.max(0, Math.min(100, Math.round(crit ? st.thCrit[idx] : st.thWarn[idx]) - base)));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (crit) st.thCrit[idx] = p + base;
                else st.thWarn[idx] = p + base;
                paint.run();
                a.dv.invalidate();
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                a.store.saveSettings();
            }
        });
        row.addView(sb, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        row.addView(val, new LinearLayout.LayoutParams(Ui.dp(a, 56), Ui.WRAP));
        return row;
    }

    // ------------------------------------------------------------------
    // Credits
    // ------------------------------------------------------------------
    private static TextView warn(MainActivity a, String s) {
        TextView t = Ui.text(a, s, 12, 0xFFFFB74D);
        t.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 4));
        return t;
    }

    private static void bgChanged(MainActivity a) {
        a.store.saveSettings();
        a.applyBackground();
    }

    // ------------------------------------------------------------------
    // Dashboards list
    // ------------------------------------------------------------------
    static Screen dashboards(final MainActivity a) {
        final Screen sc = new Screen();
        final LinearLayout body = Ui.vbox(a);
        sc.root = Ui.scaffold(a, "Dashboards", v -> a.pop(), body);
        final Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            body.removeAllViews();
            final ArrayList<View> cards = new ArrayList<View>();
            for (final Model.Dashboard d : a.store.dashboards) {
                LinearLayout card = Ui.card(a);
                boolean isDef = d.id.equals(a.store.defaultId);
                LinearLayout line = Ui.hbox(a);
                LinearLayout texts = Ui.vbox(a);
                texts.addView(Ui.text(a, d.name + (isDef ? "   (default)" : ""), 16, Ui.TEXT));
                Model.Server srv = a.serverById(d.serverId);
                texts.addView(Ui.text(a, (srv == null ? "no server" : srv.name) + "   \u2022 "
                        + d.widgets.size() + " widgets" + (d == a.dash ? "   \u2022 open now" : ""), 12, Ui.SUB));
                line.addView(texts, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
                TextView grip = Ui.text(a, "\u2630", 22, Ui.SUB);
                grip.setGravity(android.view.Gravity.CENTER);
                grip.setPadding(Ui.dp(a, 14), Ui.dp(a, 6), Ui.dp(a, 8), Ui.dp(a, 6));
                grip.setOnTouchListener(dragToReorder(a, body, cards, card, refresh[0]));
                line.addView(grip);
                card.addView(line);
                cards.add(card);
                card.setOnClickListener(v -> {
                    a.switchDashboard(d);
                    a.openHome();
                });
                card.setOnLongClickListener(v -> {
                    dashboardMenu(a, d, refresh[0]);
                    return true;
                });
                Ui.add(body, card, 8);
            }
            Ui.add(body, Ui.button(a, "+ New dashboard", v -> newDashboardDialog(a)), 16);
            Ui.add(body, Ui.button(a, "Import dashboard from text or file", v -> importDialog(a)), 8);
            Ui.add(body, Ui.button(a, "Share / export all dashboards", v ->
                    exportDialog(a, new ArrayList<Model.Dashboard>(a.store.dashboards), "grafalinux-dashboards")), 8);
            body.addView(Ui.text(a, "Tap to open. Long-press to set the default, rename, duplicate or "
                    + "delete. Drag the \u2630 handle to change the order: on the main screen, swiping left "
                    + "opens the next dashboard in this list and swiping right the previous one. "
                    + "The default dashboard opens when the app starts.", 12, Ui.SUB));
        };
        refresh[0].run();
        return sc;
    }

    /** Touch handler for the \u2630 handle: drag a dashboard card up or down, the others slide out of the way. */
    private static View.OnTouchListener dragToReorder(final MainActivity a, final LinearLayout body,
                                                      final ArrayList<View> cards, final View card,
                                                      final Runnable done) {
        final float[] last = {0};
        final int[] to = {-1};
        return (v, ev) -> {
            int from = cards.indexOf(card);
            if (from < 0) return false;
            float shift = card.getHeight() + Ui.dp(a, 8);
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    last[0] = ev.getRawY();
                    to[0] = from;
                    card.setAlpha(0.85f);
                    card.setElevation(Ui.dp(a, 8));
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dy = ev.getRawY() - last[0];
                    last[0] = ev.getRawY();
                    View first = cards.get(0);
                    View lastCard = cards.get(cards.size() - 1);
                    float minT = first.getTop() - card.getTop();
                    float maxT = (lastCard.getTop() + lastCard.getHeight()) - (card.getTop() + card.getHeight());
                    card.setTranslationY(Math.max(minT, Math.min(maxT, card.getTranslationY() + dy)));
                    // moving down: the card's bottom edge decides, moving up: its top edge. That way the
                    // card can always reach the very first and the very last place.
                    float topEdge = card.getTop() + card.getTranslationY();
                    float bottomEdge = topEdge + card.getHeight();
                    int t = from;
                    for (int k = 0; k < cards.size(); k++) {
                        if (k == from) continue;
                        View o = cards.get(k);
                        float mid = o.getTop() + o.getHeight() / 2f;
                        if (k > from && bottomEdge > mid) t++;
                        if (k < from && topEdge < mid) t--;
                    }
                    to[0] = t;
                    for (int k = 0; k < cards.size(); k++) {
                        if (k == from) continue;
                        float target = 0;
                        if (from < t && k > from && k <= t) target = -shift;
                        if (from > t && k >= t && k < from) target = shift;
                        cards.get(k).animate().translationY(target).setDuration(120).start();
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    boolean commit = ev.getActionMasked() == MotionEvent.ACTION_UP && to[0] >= 0 && to[0] != from;
                    if (commit) {
                        Model.Dashboard m = a.store.dashboards.remove(from);
                        a.store.dashboards.add(to[0], m);
                        a.store.saveDashboards();
                        a.rebuildWanted();
                        done.run();
                    } else {
                        for (View c : cards) {
                            c.animate().translationY(0).setDuration(120).start();
                        }
                        card.setAlpha(1f);
                        card.setElevation(0);
                    }
                    return true;
                }
                default:
                    return false;
            }
        };
    }

    private static void dashboardMenu(final MainActivity a, final Model.Dashboard d, final Runnable done) {
        Ui.dialog(a).setTitle(d.name)
                .setItems(new CharSequence[]{"Open", "Set as default", "Rename", "Duplicate", "Share / export", "Delete"},
                        (dlg, which) -> {
                            switch (which) {
                                case 0:
                                    a.switchDashboard(d);
                                    a.openHome();
                                    break;
                                case 1:
                                    a.store.defaultId = d.id;
                                    a.store.saveDashboards();
                                    done.run();
                                    break;
                                case 2:
                                    renameDashboard(a, d, done);
                                    break;
                                case 3:
                                    duplicateDashboard(a, d);
                                    done.run();
                                    break;
                                case 4: {
                                    ArrayList<Model.Dashboard> one = new ArrayList<Model.Dashboard>();
                                    one.add(d);
                                    exportDialog(a, one, d.name.replaceAll("[^A-Za-z0-9_-]+", "-"));
                                    break;
                                }
                                default:
                                    deleteDashboard(a, d, done);
                                    break;
                            }
                        }).show();
    }

    /** Share, copy or save one or more dashboards as text. Servers and tokens are never included. */
    private static void exportDialog(final MainActivity a, List<Model.Dashboard> list, final String fileBase) {
        final String text;
        try {
            text = Share.encode(list);
        } catch (Exception e) {
            Ui.toast(a, "Could not create the text");
            return;
        }
        final String title = list.size() == 1 ? list.get(0).name : "Grafalinux dashboards";
        String size = text.length() < 1024 ? text.length() + " bytes" : (text.length() / 1024) + " KB";
        Ui.dialog(a).setTitle("Share / export (" + size + ")")
                .setItems(new CharSequence[]{"Share as text\u2026", "Copy the text", "Save to a file\u2026"},
                        (dlg, which) -> {
                            if (which == 0) a.shareText(title, text);
                            else if (which == 1) a.copyText(text);
                            else a.saveTextFile(fileBase + ".grafalinux.txt", text);
                        })
                .setNegativeButton("Cancel", null).show();
    }

    private static void importDialog(final MainActivity a) {
        Ui.dialog(a).setTitle("Import dashboard")
                .setItems(new CharSequence[]{"Paste text\u2026", "Open a file\u2026"}, (dlg, which) -> {
                    if (which == 0) pasteDialog(a);
                    else a.openTextFile();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private static void pasteDialog(final MainActivity a) {
        final EditText box = Ui.edit(a, "Paste the text here (it starts with GRAFALINUX1:)", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        box.setSingleLine(false);
        box.setMinLines(4);
        box.setMaxLines(8);
        try {
            ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence c = cm.getPrimaryClip().getItemAt(0).coerceToText(a);
                if (c != null && c.toString().contains(Share.PREFIX)) box.setText(c);
            }
        } catch (Exception ignored) {
        }
        LinearLayout wrap = Ui.vbox(a);
        wrap.setPadding(Ui.dp(a, 20), Ui.dp(a, 8), Ui.dp(a, 20), 0);
        wrap.addView(Ui.text(a, "Imported dashboards use the server of the dashboard you have open now. "
                + "Sensors your PC does not have will show \"--\".", 12, Ui.SUB));
        wrap.addView(box);
        Ui.dialog(a).setTitle("Import dashboard").setView(wrap)
                .setPositiveButton("Import", (dlg, which) -> importText(a, box.getText().toString()))
                .setNegativeButton("Cancel", null).show();
    }

    /** Adds the dashboards found in text (pasted, or read from a file) and shows the list again. */
    static void importText(final MainActivity a, String text) {
        try {
            List<Model.Dashboard> list = Share.decode(text, a.dash.serverId);
            for (Model.Dashboard d : list) {
                boolean taken = false;
                for (Model.Dashboard o : a.store.dashboards) {
                    if (o.name.equals(d.name)) taken = true;
                }
                if (taken) d.name = d.name + " (imported)";
                a.store.dashboards.add(d);
            }
            a.store.saveDashboards();
            Ui.toast(a, list.size() == 1 ? "Imported \"" + list.get(0).name + "\"" : "Imported " + list.size() + " dashboards");
            a.reopenDashboards();
        } catch (Exception e) {
            Ui.dialog(a).setTitle("Could not import")
                    .setMessage(e.getMessage() != null ? e.getMessage() : "The text could not be read.")
                    .setPositiveButton("OK", null).show();
        }
    }

    private static void renameDashboard(final MainActivity a, final Model.Dashboard d, final Runnable done) {
        final EditText name = Ui.edit(a, "Dashboard name", d.name, InputType.TYPE_CLASS_TEXT);
        LinearLayout box = Ui.vbox(a);
        box.setPadding(Ui.dp(a, 20), Ui.dp(a, 8), Ui.dp(a, 20), 0);
        box.addView(name);
        Ui.dialog(a).setTitle("Rename dashboard").setView(box)
                .setPositiveButton("OK", (dlg, which) -> {
                    String n = name.getText().toString().trim();
                    if (n.length() > 0) d.name = n;
                    a.store.saveDashboards();
                    done.run();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private static void duplicateDashboard(MainActivity a, Model.Dashboard d) {
        try {
            Model.Dashboard cp = Model.Dashboard.fromJson(d.toJson());
            cp.id = Model.newId();
            cp.name = d.name + " copy";
            int i = a.store.dashboards.indexOf(d);
            a.store.dashboards.add(i + 1, cp);
            a.store.saveDashboards();
        } catch (JSONException e) {
            Ui.toast(a, "Could not duplicate");
        }
    }

    private static void deleteDashboard(final MainActivity a, final Model.Dashboard d, final Runnable done) {
        if (a.store.dashboards.size() <= 1) {
            Ui.toast(a, "Keep at least one dashboard");
            return;
        }
        Ui.dialog(a).setTitle("Delete \"" + d.name + "\"?")
                .setPositiveButton("Delete", (dlg, which) -> {
                    a.store.dashboards.remove(d);
                    if (d.id.equals(a.store.defaultId)) a.store.defaultId = a.store.dashboards.get(0).id;
                    a.store.saveDashboards();
                    if (d == a.dash) a.switchDashboard(a.store.defaultDashboard());
                    done.run();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private static void newDashboardDialog(final MainActivity a) {
        final EditText name = Ui.edit(a, "Dashboard name",
                "Dashboard " + (a.store.dashboards.size() + 1), InputType.TYPE_CLASS_TEXT);
        LinearLayout box = Ui.vbox(a);
        box.setPadding(Ui.dp(a, 20), Ui.dp(a, 8), Ui.dp(a, 20), 0);
        box.addView(name);
        Ui.dialog(a).setTitle("New dashboard").setView(box)
                .setPositiveButton("Create", (dlg, which) -> {
                    Model.Dashboard nd = new Model.Dashboard();
                    String n = name.getText().toString().trim();
                    if (n.length() > 0) nd.name = n;
                    nd.serverId = a.dash.serverId;
                    nd.fit();
                    a.store.dashboards.add(nd);
                    a.store.saveDashboards();
                    a.switchDashboard(nd);
                    a.openHome();
                })
                .setNegativeButton("Cancel", null).show();
    }

    static Screen credits(final MainActivity a) {
        final Screen sc = new Screen();
        LinearLayout body = Ui.vbox(a);
        sc.root = Ui.scaffold(a, "Credits", v -> a.pop(), body);
        body.addView(Ui.text(a, "Grafalinux System Monitor", 22, Ui.TEXT));
        Ui.add(body, Ui.text(a, "Version: " + appVersion(a), 15, Ui.SUB), 6);
        Ui.add(body, Ui.text(a, "Author: ItsNotMeBro87 and Claude", 15, Ui.TEXT), 18);
        Ui.add(body, Ui.text(a, "License: GPLv3", 15, Ui.TEXT), 18);
        Ui.add(body, Ui.text(a, "This program is free software: you can redistribute it and/or modify it "
                + "under the terms of the GNU General Public License version 3 as published by the Free "
                + "Software Foundation. It is distributed in the hope that it will be useful, but WITHOUT "
                + "ANY WARRANTY. See https://www.gnu.org/licenses/gpl-3.0.html", 13, Ui.SUB), 6);
        Ui.add(body, Ui.text(a, "Data comes from the linmon-agent service running on your PC.", 13, Ui.SUB), 18);
        return sc;
    }

    // ------------------------------------------------------------------
    // Widget editor
    // ------------------------------------------------------------------
    static Screen widgetEditor(final MainActivity a, final Model.Widget w, final boolean isNew) {
        final Model.Settings st = a.store.settings;
        final LinearLayout body = Ui.vbox(a);
        final Screen sc = new Screen() {
            @Override
            void onClose() {
                boolean needsSensors = w.type != Model.TEXT && w.type != Model.CLOCK && w.type != Model.MEDIA && w.type != Model.ANDROID;
                if (isNew && needsSensors && w.series.isEmpty()) a.dash.widgets.remove(w);
                a.onDashChanged();
            }

            @Override
            boolean needsData() {
                return true;
            }
        };
        sc.root = Ui.scaffold(a, isNew ? "New widget" : "Edit widget", v -> a.pop(), body);

        final Runnable[] refresh = {null};
        final Runnable ref = () -> {
            if (refresh[0] != null) refresh[0].run();
        };

        body.addView(Ui.header(a, "Appearance"));
        body.addView(labeled(a, "Style", choice(a, "Widget style", Model.TYPE_NAMES,
                Model.typeIndex(w.type), which -> {
                    w.type = Model.TYPE_IDS[which];
                    ref.run();
                })));
        final EditText title = Ui.edit(a, "Title (optional)", w.title, InputType.TYPE_CLASS_TEXT);
        Ui.onText(title, s -> {
            w.title = s;
            ref.run();
        });
        Ui.add(body, title, 4);

        final LinearLayout gMedia = group(body);
        gMedia.addView(Ui.header(a, "Media player"));
        String[] parts = {"Album cover", "Title", "Artist", "Album name", "Progress bar", "Previous button",
                "Play / pause button", "Next button", "Shuffle button", "Repeat button"};
        for (int i = 0; i < parts.length; i++) {
            final int bit = 1 << i;
            Ui.add(gMedia, check(a, parts[i], (w.mediaShow & bit) != 0, (box, on) -> {
                w.mediaShow = on ? w.mediaShow | bit : w.mediaShow & ~bit;
                ref.run();
            }), 2);
        }
        gMedia.addView(labeled(a, "Background", choice(a, "Background",
                new String[]{"Panel (default)", "Album accent colour", "Album cover (experimental)"}, w.mediaBg, which -> {
                    w.mediaBg = which;
                    ref.run();
                })));

        final LinearLayout gApp = group(body);
        Ui.add(gApp, Ui.button(a, "Choose Android widget", v -> AndroidWidgets.pick(a, w)), 4);

        final LinearLayout gText = group(body);
        final EditText textField = Ui.edit(a, "Text", w.text,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        textField.setSingleLine(false);
        textField.setMinLines(2);
        Ui.onText(textField, s -> w.text = s);
        Ui.add(gText, textField, 4);

        final LinearLayout gTitlePos = group(body);
        gTitlePos.addView(labeled(a, "Title position", choice(a, "Title position",
                new String[]{"Above the graph", "Floating over the graph", "Hidden"}, w.titlePos,
                which -> w.titlePos = which)));
        final LinearLayout gTitleCol = group(body);
        gTitleCol.addView(Ui.colorRow(a, "Title colour", w.titleColor != 0 ? w.titleColor : st.fontColor,
                st.fontColor, col -> w.titleColor = (col == st.fontColor) ? 0 : col));
        final LinearLayout gTextCol = group(body);
        gTextCol.addView(Ui.colorRow(a, "Text colour", w.titleColor != 0 ? w.titleColor : st.fontColor,
                st.fontColor, col -> w.titleColor = (col == st.fontColor) ? 0 : col));

        final LinearLayout gAlign = group(body);
        gAlign.addView(labeled(a, "Text alignment", choice(a, "Text alignment", Model.ALIGN_NAMES, w.align,
                which -> w.align = which)));
        final LinearLayout gNames = group(body);
        gNames.addView(labeled(a, "Sensor names", choice(a, "Sensor names", Model.NAME_MODE_NAMES, w.nameMode,
                which -> w.nameMode = which)));
        body.addView(labeled(a, "Text size", choice(a, "Text size", Model.TEXT_SIZE_NAMES, w.textSize,
                which -> w.textSize = which)));

        final LinearLayout gStacked = group(body);
        gStacked.addView(check(a, "Stacked (bars touch with text inside; gauges and donuts become concentric rings)",
                w.stacked, (btn, on) -> {
                    w.stacked = on;
                    ref.run();
                }));
        body.addView(labeled(a, "Corners and line ends", choice(a, "Corners and line ends", Model.CORNER_NAMES,
                w.corners, which -> w.corners = which)));
        final LinearLayout gVertical = group(body);
        gVertical.addView(check(a, "Vertical bars (columns instead of rows)", w.vertical,
                (btn, on) -> w.vertical = on));
        final LinearLayout gGap = group(body);
        gGap.addView(Ui.stepper(a, "Gap between stacked rings (dp)", new Ui.Range() {
            public int min() { return 0; }
            public int max() { return 12; }
            public int get() { return w.ringGap; }
            public void set(int v) { w.ringGap = v; }
        }));
        final LinearLayout gThickGauge = group(body);
        gThickGauge.addView(labeled(a, "Ring thickness", choice(a, "Ring thickness",
                new String[]{"Thin", "Normal", "Thick"}, Math.min(w.ringThick, 2),
                which -> w.ringThick = which)));
        final LinearLayout gThickDonut = group(body);
        gThickDonut.addView(labeled(a, "Ring thickness", choice(a, "Ring thickness",
                new String[]{"Thin", "Normal", "Thick", "Full (pie)"}, w.ringThick,
                which -> w.ringThick = which)));

        body.addView(Ui.header(a, "Panel style"));
        body.addView(labeled(a, "Panel style", choice(a, "Panel style", Model.STYLE_NAMES, w.style,
                which -> {
                    w.style = which;
                    ref.run();
                })));
        final LinearLayout gBarStyle = group(body);
        gBarStyle.addView(labeled(a, "Bar style", choice(a, "Bar style", Model.BAR_STYLE_NAMES, w.barStyle,
                which -> w.barStyle = which)));
        final LinearLayout gSpark = group(body);
        gSpark.addView(check(a, "Sparkline behind the number", w.sparkline, (btn, on) -> w.sparkline = on));
        final LinearLayout gBands = group(body);
        gBands.addView(check(a, "Threshold bands around the gauge", w.bands, (btn, on) -> w.bands = on));
        final LinearLayout gLegend = group(body);
        gLegend.addView(check(a, "Legend table with last and max values", w.legendTable,
                (btn, on) -> w.legendTable = on));

        final LinearLayout gClock = group(body);
        gClock.addView(Ui.header(a, "Clock"));
        gClock.addView(labeled(a, "Clock style", choice(a, "Clock style",
                new String[]{"Digital, 24-hour", "Digital, 12-hour (AM/PM)", "Analog"}, w.clockMode,
                which -> w.clockMode = which)));
        gClock.addView(check(a, "Show seconds", w.clockSeconds, (btn, on) -> w.clockSeconds = on));
        gClock.addView(check(a, "Show the date", w.clockDate, (btn, on) -> {
            w.clockDate = on;
            ref.run();
        }));
        final LinearLayout gDate = group(gClock);
        final EditText fmt = Ui.edit(a, "Date format, e.g. EEE, d MMM yyyy", w.clockFormat,
                InputType.TYPE_CLASS_TEXT);
        Ui.onText(fmt, s -> w.clockFormat = s);
        Ui.add(gDate, fmt, 4);
        final String[] presetNames = {"Choose a preset\u2026", "Weekday, day month (EEE, d MMM yyyy)",
                "Long (EEEE, d MMMM yyyy)", "Day/month/year (dd/MM/yyyy)", "Month/day/year (MM/dd/yyyy)",
                "Year-month-day (yyyy-MM-dd)", "Short (d MMM)"};
        final String[] presetFormats = {"", "EEE, d MMM yyyy", "EEEE, d MMMM yyyy", "dd/MM/yyyy", "MM/dd/yyyy",
                "yyyy-MM-dd", "d MMM"};
        gDate.addView(labeled(a, "Date presets", choice(a, "Date presets", presetNames, 0, which -> {
            if (which > 0) {
                w.clockFormat = presetFormats[which];
                fmt.setText(presetFormats[which]);
            }
        })));
        gDate.addView(Ui.text(a, "Format letters: EEEE = weekday, d = day, MMMM = month name, yyyy = year, "
                + "HH = hour. The date follows the phone's language.", 12, Ui.SUB));

        body.addView(Ui.header(a, "Position and size (grid cells)"));
        body.addView(Ui.stepper(a, "Column", new Ui.Range() {
            public int min() { return 0; }
            public int max() { return Math.max(0, a.dash.cols - w.w); }
            public int get() { return w.x; }
            public void set(int v) { w.x = v; }
        }, 1));
        body.addView(Ui.stepper(a, "Row", new Ui.Range() {
            public int min() { return 0; }
            public int max() { return Math.max(0, Model.MAX_ROWS - w.h); }
            public int get() { return w.y; }
            public void set(int v) { w.y = v; }
        }, 1));
        body.addView(Ui.stepper(a, "Width", new Ui.Range() {
            public int min() { return 1; }
            public int max() { return Math.max(1, a.dash.cols - w.x); }
            public int get() { return w.w; }
            public void set(int v) { w.w = v; }
        }));
        body.addView(Ui.stepper(a, "Height", new Ui.Range() {
            public int min() { return 1; }
            public int max() { return Math.max(1, Model.MAX_ROWS - w.y); }
            public int get() { return w.h; }
            public void set(int v) { w.h = v; }
        }));

        final LinearLayout gSensors = group(body);
        gSensors.addView(Ui.header(a, "Sensors"));
        final LinearLayout list = Ui.vbox(a);
        gSensors.addView(list);
        final Runnable[] rebuild = new Runnable[1];
        rebuild[0] = () -> {
            list.removeAllViews();
            if (w.series.isEmpty()) {
                list.addView(Ui.text(a, "No sensors yet. Add one below.", 13, Ui.SUB));
            }
            for (final Model.Series s : new ArrayList<Model.Series>(w.series)) {
                LinearLayout row = Ui.hbox(a);
                row.setBackground(Ui.round(a, Ui.SURFACE, 8));
                row.setPadding(Ui.dp(a, 12), Ui.dp(a, 4), Ui.dp(a, 4), Ui.dp(a, 4));
                row.addView(Ui.swatch(a, s.color), new LinearLayout.LayoutParams(Ui.dp(a, 24), Ui.dp(a, 24)));
                TextView name = Ui.text(a, seriesName(a, s), 14, Ui.TEXT);
                name.setPadding(Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10));
                row.addView(name, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
                TextView up = Ui.text(a, "\u25B2", 14, Ui.SUB);
                up.setPadding(Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10));
                up.setOnClickListener(v -> {
                    int idx = w.series.indexOf(s);
                    if (idx > 0) {
                        w.series.remove(idx);
                        w.series.add(idx - 1, s);
                        rebuild[0].run();
                    }
                });
                TextView dn = Ui.text(a, "\u25BC", 14, Ui.SUB);
                dn.setPadding(Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10));
                dn.setOnClickListener(v -> {
                    int idx = w.series.indexOf(s);
                    if (idx >= 0 && idx < w.series.size() - 1) {
                        w.series.remove(idx);
                        w.series.add(idx + 1, s);
                        rebuild[0].run();
                    }
                });
                row.addView(up);
                row.addView(dn);
                TextView del = Ui.text(a, "\u2715", 18, Ui.SUB);
                del.setPadding(Ui.dp(a, 14), Ui.dp(a, 10), Ui.dp(a, 14), Ui.dp(a, 10));
                del.setOnClickListener(v -> {
                    w.series.remove(s);
                    rebuild[0].run();
                });
                row.addView(del);
                row.setOnClickListener(v -> seriesDialog(a, s, rebuild[0]));
                Ui.add(list, row, 6);
            }
        };
        rebuild[0].run();
        Ui.add(gSensors, Ui.button(a, "+ Add sensor", v -> a.push(picker(a, sensor -> {
            Model.Series ns = new Model.Series();
            ns.sensorId = sensor.id;
            ns.color = Ui.PALETTE[w.series.size() % Ui.PALETTE.length];
            w.series.add(ns);
            rebuild[0].run();
        }))), 10);
        gSensors.addView(Ui.text(a, "Tap a sensor to change its label, colour or range. "
                + "Gauges, bars and graphs can show several sensors at once.", 12, Ui.SUB));

        Ui.add(body, Ui.button(a, "Duplicate widget", v -> a.duplicateWidget(w)), 22);
        TextView del = Ui.button(a, "Delete widget", v -> Ui.dialog(a).setTitle("Delete this widget?")
                .setPositiveButton("Delete", (dlg, which) -> {
                    a.dash.widgets.remove(w);
                    a.pop();
                })
                .setNegativeButton("Cancel", null).show());
        del.setTextColor(Ui.DANGER);
        Ui.add(body, del, 10);

        // show only the options that matter for the chosen widget type and panel style
        refresh[0] = () -> {
            int t = w.type;
            boolean sensorType = t != Model.TEXT && t != Model.CLOCK && t != Model.MEDIA && t != Model.ANDROID;
            boolean hasTitle = w.title.length() > 0;
            boolean graf = w.style == 2 || (w.style == 0 && st.panelStyle == 1);
            boolean ring = t == Model.GAUGE || t == Model.DONUT;
            show(gMedia, t == Model.MEDIA);
            show(gApp, t == Model.ANDROID);
            show(gText, t == Model.TEXT);
            show(gTitlePos, hasTitle);
            show(gTitleCol, hasTitle && sensorType);
            show(gTextCol, !sensorType);
            show(gAlign, t == Model.NUMBER || t == Model.TEXT || t == Model.CLOCK
                    || (t == Model.BAR && w.stacked) || (hasTitle && !graf));
            show(gNames, sensorType);
            show(gStacked, t == Model.BAR || ring);
            show(gVertical, t == Model.BAR);
            show(gGap, ring && w.stacked);
            show(gThickGauge, t == Model.GAUGE);
            show(gThickDonut, t == Model.DONUT);
            show(gBarStyle, graf && t == Model.BAR);
            show(gSpark, graf && t == Model.NUMBER);
            show(gBands, graf && t == Model.GAUGE);
            show(gLegend, graf && (t == Model.LINE || t == Model.AREA));
            show(gClock, t == Model.CLOCK);
            show(gDate, w.clockDate);
            show(gSensors, sensorType);
        };
        refresh[0].run();
        return sc;
    }

    /** A container for one option (or a few related ones) that can be shown or hidden as a unit. */
    private static LinearLayout group(ViewGroup parent) {
        LinearLayout g = Ui.vbox(parent.getContext());
        parent.addView(g, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        return g;
    }

    private static void show(View v, boolean on) {
        v.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    private static String seriesName(MainActivity a, Model.Series s) {
        if (s.label.length() > 0) return s.label;
        Sensors.Sensor sn = a.latest == null ? null : a.latest.map.get(s.sensorId);
        return sn != null ? sn.label : s.sensorId;
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }

    private static double parse(EditText e) {
        try {
            return Double.parseDouble(e.getText().toString().trim());
        } catch (NumberFormatException ex) {
            return Double.NaN;
        }
    }

    private static void seriesDialog(final MainActivity a, final Model.Series s, final Runnable done) {
        LinearLayout box = Ui.vbox(a);
        box.setPadding(Ui.dp(a, 20), Ui.dp(a, 8), Ui.dp(a, 20), 0);
        Sensors.Sensor sn = a.latest == null ? null : a.latest.map.get(s.sensorId);
        box.addView(Ui.text(a, "Sensor: " + (sn != null ? sn.label : s.sensorId), 13, Ui.SUB));
        final EditText label = Ui.edit(a, "Custom label (optional)", s.label, InputType.TYPE_CLASS_TEXT);
        box.addView(label);

        final String[] iconIds = new String[Icons.NAMES.length + 2];
        final String[] iconLabels = new String[Icons.NAMES.length + 2];
        iconIds[0] = "";
        iconLabels[0] = "Automatic";
        iconIds[1] = "none";
        iconLabels[1] = "No icon";
        int curIcon = 0;
        for (int i = 0; i < Icons.NAMES.length; i++) {
            iconIds[i + 2] = Icons.NAMES[i];
            iconLabels[i + 2] = Icons.LABELS[i];
        }
        for (int i = 0; i < iconIds.length; i++) {
            if (iconIds[i].equals(s.icon)) curIcon = i;
        }
        final String[] chosenIcon = {s.icon};
        box.addView(labeled(a, "Icon", choice(a, "Icon", iconLabels, curIcon,
                which -> chosenIcon[0] = iconIds[which])));

        final int[] fanMode = {s.fanMode};
        if (sn != null && sn.fan) {
            box.addView(labeled(a, "Fan speed shown as", choice(a, "Fan speed shown as",
                    new String[]{"Follow global setting", "Percentage", "RPM"}, s.fanMode,
                    which -> fanMode[0] = which)));
            box.addView(Ui.text(a, "For fans, Minimum and Maximum (below) mean the RPM at 0% and at 100%, "
                    + "so the app can convert between percentage and RPM.", 12, Ui.SUB));
        }
        final int[] colour = {s.color};
        box.addView(Ui.colorRow(a, "Colour", s.color, Model.WHITE, c2 -> colour[0] = c2));
        int numType = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                | InputType.TYPE_NUMBER_FLAG_SIGNED;
        final EditText mn = Ui.edit(a, "Minimum (blank = automatic)",
                Double.isNaN(s.min) ? "" : fmt(s.min), numType);
        final EditText mx = Ui.edit(a, "Maximum (blank = automatic)",
                Double.isNaN(s.max) ? "" : fmt(s.max), numType);
        box.addView(mn);
        box.addView(mx);
        Ui.dialog(a).setTitle("Edit sensor").setView(box)
                .setPositiveButton("OK", (dlg, which) -> {
                    s.label = label.getText().toString().trim();
                    s.color = colour[0];
                    s.icon = chosenIcon[0];
                    s.fanMode = fanMode[0];
                    s.min = parse(mn);
                    s.max = parse(mx);
                    done.run();
                })
                .setNegativeButton("Cancel", null).show();
    }
}
