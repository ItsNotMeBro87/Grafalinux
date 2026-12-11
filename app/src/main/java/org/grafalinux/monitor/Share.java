package org.grafalinux.monitor;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Turns dashboards into one line of text (compressed JSON) and back, so they can be shared in a chat,
 * saved to a file or moved to another phone. Servers and tokens are never included.
 *
 * Format: GRAFALINUX1:<base64 of gzip of JSON>:   (the closing colon lets the importer ignore text around it)
 */
final class Share {
    static final String PREFIX = "GRAFALINUX1:";
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_DASHBOARDS = 30;
    private static final int MAX_WIDGETS = 150;

    private Share() {
    }

    static String encode(List<Model.Dashboard> list) throws Exception {
        JSONObject root = new JSONObject();
        root.put("grafalinux", 1);
        root.put("kind", "dashboards");
        JSONArray arr = new JSONArray();
        for (Model.Dashboard d : list) {
            JSONObject o = d.toJson();
            o.put("serverId", "");
            o.put("locked", false);
            arr.put(o);
        }
        root.put("dashboards", arr);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        GZIPOutputStream gz = new GZIPOutputStream(bos);
        gz.write(root.toString().getBytes("UTF-8"));
        gz.close();
        return PREFIX + Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP) + ":";
    }

    /** Returns new dashboards with fresh ids, attached to serverId. Throws a readable message on bad input. */
    static List<Model.Dashboard> decode(String text, String serverId) throws Exception {
        int i = text == null ? -1 : text.indexOf(PREFIX);
        if (i < 0) throw new IOException("This is not a Grafalinux dashboard text.");
        int s = i + PREFIX.length();
        int e = text.indexOf(':', s);
        String b64 = (e < 0 ? text.substring(s) : text.substring(s, e)).replaceAll("\\s+", "");
        byte[] zipped;
        try {
            zipped = Base64.decode(b64, Base64.DEFAULT);
        } catch (IllegalArgumentException ex) {
            throw new IOException("The text is damaged or incomplete. Copy all of it and try again.");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(zipped));
            byte[] buf = new byte[8192];
            int n;
            while ((n = gz.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > MAX_BYTES) throw new IOException("The dashboard text is too large.");
            }
        } catch (IOException ex) {
            if (ex.getMessage() != null && ex.getMessage().startsWith("The ")) throw ex;
            throw new IOException("The text is damaged or incomplete. Copy all of it and try again.");
        }
        JSONObject root = new JSONObject(new String(out.toByteArray(), "UTF-8"));
        if (root.optInt("grafalinux", 0) != 1) {
            throw new IOException("This text comes from a newer version of Grafalinux. Update the app first.");
        }
        JSONArray arr = root.getJSONArray("dashboards");
        if (arr.length() == 0 || arr.length() > MAX_DASHBOARDS) throw new IOException("No dashboards found in the text.");
        ArrayList<Model.Dashboard> list = new ArrayList<Model.Dashboard>();
        for (int k = 0; k < arr.length(); k++) {
            Model.Dashboard d = Model.Dashboard.fromJson(arr.getJSONObject(k));
            if (d.widgets.size() > MAX_WIDGETS) throw new IOException("A dashboard in the text has too many widgets.");
            d.id = Model.newId();
            d.serverId = serverId == null ? "" : serverId;
            d.locked = false;
            for (Model.Widget w : d.widgets) w.id = Model.newId();
            d.fit();
            list.add(d);
        }
        return list;
    }
}
