package org.grafalinux.monitor;

import android.app.AlertDialog;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Hosts other apps' home screen widgets inside a dashboard. */
final class AndroidWidgets {
    static final int REQ_BIND = 7101, REQ_CONFIGURE = 7102;
    static AppWidgetHost host;
    private static int pendingId;
    private static String pendingWidget, pendingProvider;

    static AppWidgetHost host(Context c) {
        if (host == null) host = new AppWidgetHost(c.getApplicationContext(), 0x6772);
        return host;
    }

    /** The system's info for this widget, or null if it has to be picked (again) on this phone. */
    static AppWidgetProviderInfo info(Context c, Model.Widget w) {
        if (w.appWidgetId == 0) return null;
        AppWidgetProviderInfo i = AppWidgetManager.getInstance(c).getAppWidgetInfo(w.appWidgetId);
        return i != null && i.provider.flattenToString().equals(w.appProvider) ? i : null;
    }

    static String name(Context c, AppWidgetProviderInfo i) {
        PackageManager pm = c.getPackageManager();
        String app = i.provider.getPackageName();
        try {
            app = pm.getApplicationLabel(pm.getApplicationInfo(app, 0)).toString();
        } catch (PackageManager.NameNotFoundException ignored) {
            // hidden by package visibility: keep the package name
        }
        return app + ": " + i.loadLabel(pm);
    }

    static void pick(final MainActivity a, final Model.Widget w) {
        final List<AppWidgetProviderInfo> all = AppWidgetManager.getInstance(a).getInstalledProviders();
        Collections.sort(all, new Comparator<AppWidgetProviderInfo>() {
            @Override
            public int compare(AppWidgetProviderInfo x, AppWidgetProviderInfo y) {
                return name(a, x).compareToIgnoreCase(name(a, y));
            }
        });
        String[] names = new String[all.size()];
        for (int i = 0; i < names.length; i++) names[i] = name(a, all.get(i));
        new AlertDialog.Builder(a).setTitle("Android widget").setItems(names, (dlg, which) -> {
            AppWidgetProviderInfo p = all.get(which);
            pendingId = host(a).allocateAppWidgetId();
            pendingWidget = w.id;
            pendingProvider = p.provider.flattenToString();
            remember(a, pendingId);
            try {
                if (AppWidgetManager.getInstance(a).bindAppWidgetIdIfAllowed(pendingId, p.provider)) {
                    configure(a);
                } else {
                    a.startActivityForResult(new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingId)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, p.provider), REQ_BIND);
                }
            } catch (Exception e) {
                Toast.makeText(a, "This phone would not add that widget", Toast.LENGTH_LONG).show();
            }
        }).show();
    }

    private static void configure(MainActivity a) {
        AppWidgetProviderInfo i = AppWidgetManager.getInstance(a).getAppWidgetInfo(pendingId);
        if (i != null && i.configure != null) {
            try {
                host(a).startAppWidgetConfigureActivityForResult(a, pendingId, 0, REQ_CONFIGURE, null);
                return;
            } catch (Exception ignored) {
                // some setup screens are private to their app: add the widget as it is
            }
        }
        finish(a);
    }

    static boolean onResult(MainActivity a, int req, boolean ok) {
        if (req != REQ_BIND && req != REQ_CONFIGURE) return false;
        if (!ok) {
            if (pendingId != 0) host(a).deleteAppWidgetId(pendingId);
            pendingId = 0;
        } else if (req == REQ_BIND) {
            configure(a);
        } else {
            finish(a);
        }
        return true;
    }

    private static void finish(MainActivity a) {
        for (Model.Dashboard d : a.store.dashboards) {
            for (Model.Widget w : d.widgets) {
                if (pendingId == 0 || !w.id.equals(pendingWidget)) continue;
                w.appWidgetId = pendingId;
                w.appProvider = pendingProvider;
                a.store.saveDashboard(d);
            }
        }
        pendingId = 0;
        a.onDashChanged();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("android_widgets", Context.MODE_PRIVATE);
    }

    private static void remember(Context c, int id) {
        Set<String> s = new HashSet<String>(prefs(c).getStringSet("ids", new HashSet<String>()));
        s.add(String.valueOf(id));
        prefs(c).edit().putStringSet("ids", s).apply();
    }

    /** Frees widget ids that no dashboard uses. Run on start only, so that undo keeps working. */
    static void cleanUp(Context c, List<Model.Dashboard> dashboards) {
        HashSet<String> used = new HashSet<String>();
        for (Model.Dashboard d : dashboards) {
            for (Model.Widget w : d.widgets) used.add(String.valueOf(w.appWidgetId));
        }
        used.add(String.valueOf(pendingId));
        ArrayList<String> ids = new ArrayList<String>(prefs(c).getStringSet("ids", new HashSet<String>()));
        for (String id : new ArrayList<String>(ids)) {
            if (used.contains(id)) continue;
            host(c).deleteAppWidgetId(Integer.parseInt(id));
            ids.remove(id);
        }
        prefs(c).edit().putStringSet("ids", new HashSet<String>(ids)).apply();
    }
}
