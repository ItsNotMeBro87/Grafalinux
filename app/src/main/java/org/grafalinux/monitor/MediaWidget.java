package org.grafalinux.monitor;

import android.graphics.*;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;

/** Now-playing widget: art, text, progress and buttons, laid out to suit the box. */
final class MediaWidget {
    static Model.Server server;
    private static final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private static final HashMap<String, RectF[]> hits = new HashMap<String, RectF[]>();   // previous, play, next
    private static final String[] ACTIONS = {"previous", "playpause", "next"};
    private static Bitmap art;
    private static String artId = "";
    private static boolean allowed;

    static void draw(View v, Canvas c, String id, float l, float t, float r, float b, JSONObject m, int color) {
        float d = v.getResources().getDisplayMetrics().density, w = r - l, h = b - t;
        hits.remove(id);
        if (m == null || !m.optBoolean("active")) {
            line(c, m == null ? "No data" : "Nothing playing", l, r, (t + b) / 2, Math.min(14 * d, h / 3), color, true);
            return;
        }
        allowed = m.optBoolean("control");
        loadArt(v, m.optString("art"));
        String title = m.optString("title"), sub = m.optString("artist");
        String album = m.optString("album");
        boolean playing = m.optBoolean("playing");
        RectF[] hit = {new RectF(), new RectF(), new RectF()};
        hits.put(id, hit);

        if (w < 130 * d && h < 130 * d) {                       // tiny: art with play / pause on it
            art(c, l, t, w, h);
            float s = Math.min(w, h) * 0.5f;
            hit[1].set(l + (w - s) / 2, t + (h - s) / 2, l + (w + s) / 2, t + (h + s) / 2);
            p.setColor(0x99000000);
            c.drawOval(hit[1], p);
            icon(c, hit[1], 1, playing, Color.WHITE);
            return;
        }
        float x, y, bottom = b;
        boolean wide = w > h * 1.6f;
        boolean small = !wide && h < 220 * d;
        float ts = Math.max(10 * d, Math.min(18 * d, h * (wide ? 0.13f : 0.065f)));
        float bs = Math.min(ts * 2.2f, (wide ? w - h : w) / 3f);
        if (wide) {
            float side = Math.min(h, w * 0.42f);
            art(c, l, t, side, h);
            x = l + side + 8 * d;
            y = t + ts;
        } else {
            float below = small ? ts * 1.6f + bs : ts * 5.2f + bs;
            float ah = Math.max(0, h - below);
            art(c, l, t, w, ah);
            x = l;
            y = t + ah + ts * 1.2f;
        }
        line(c, title, x, r, y, ts, color, !wide);
        float by = bottom - bs;
        if (!small) {
            String second = album.length() > 0 && sub.length() > 0 ? sub + " - " + album : sub + album;
            if (y + ts * 1.3f < by) line(c, second, x, r, y += ts * 1.3f, ts * 0.85f, color, !wide);
            double len = m.optDouble("length_s", 0), pos = m.optDouble("position_s", 0);
            float py = by - ts * 1.2f;
            if (len > 0 && py > y) {
                p.setColor(0x44FFFFFF);
                c.drawRect(x, py, r, py + 3 * d, p);
                p.setColor(color);
                c.drawRect(x, py, x + (r - x) * (float) Math.max(0, Math.min(1, pos / len)), py + 3 * d, p);
                line(c, time(pos), x, r, by - ts * 0.1f, ts * 0.7f, color, false);
                String end = time(len);
                tp.setTextSize(ts * 0.7f);
                c.drawText(end, r - tp.measureText(end), by - ts * 0.1f, tp);
            }
        }
        float cx = (x + r) / 2;
        for (int i = small ? 1 : 0; i < (small ? 2 : 3); i++) {
            float bx = cx + (i - 1.5f) * bs;
            hit[i].set(bx, by, bx + bs, by + bs);
            icon(c, hit[i], i, playing, allowed ? color : (color & 0x00FFFFFF) | 0x55000000);
        }
    }

    private static String time(double s) {
        int n = (int) s;
        return n / 60 + ":" + (n % 60 < 10 ? "0" : "") + n % 60;
    }

    private static void line(Canvas c, String s, float l, float r, float y, float size, int color, boolean center) {
        tp.setTextSize(size);
        tp.setColor(color);
        String e = TextUtils.ellipsize(s, tp, r - l, TextUtils.TruncateAt.END).toString();
        c.drawText(e, center ? l + (r - l - tp.measureText(e)) / 2 : l, y, tp);
    }

    private static void art(Canvas c, float l, float t, float w, float h) {
        float s = Math.min(w, h);
        if (s < 8) return;
        RectF box = new RectF(l + (w - s) / 2, t + (h - s) / 2, l + (w + s) / 2, t + (h + s) / 2);
        if (art != null) {
            p.setColor(Color.WHITE);
            c.drawBitmap(art, null, box, p);
        } else {
            p.setColor(0x22FFFFFF);
            c.drawRect(box, p);
        }
    }

    private static void icon(Canvas c, RectF r, int which, boolean playing, int color) {
        float x = r.centerX(), y = r.centerY(), u = r.width() * 0.2f;
        p.setColor(color);
        if (which == 1 && playing) {
            c.drawRect(x - u, y - u, x - u * 0.3f, y + u, p);
            c.drawRect(x + u * 0.3f, y - u, x + u, y + u, p);
            return;
        }
        float dir = which == 0 ? -1 : 1;
        Path path = new Path();
        path.moveTo(x - dir * u * 0.8f, y - u);
        path.lineTo(x + dir * u * 0.8f, y);
        path.lineTo(x - dir * u * 0.8f, y + u);
        path.close();
        c.drawPath(path, p);
        if (which != 1) c.drawRect(x + dir * u * 0.8f - u * 0.2f, y - u, x + dir * u * 0.8f + u * 0.2f, y + u, p);
    }

    static void tap(final View v, String id, float x, float y) {
        RectF[] hit = hits.get(id);
        final Model.Server s = server;
        if (hit == null || s == null) return;
        for (int i = 0; i < 3; i++) {
            if (!hit[i].contains(x, y)) continue;
            if (!allowed) {
                Toast.makeText(v.getContext(), "Tick \"Media control\" for this phone on the PC", Toast.LENGTH_LONG).show();
                return;
            }
            final String body = "{\"action\":\"" + ACTIONS[i] + "\"}";
            new Thread(() -> {
                try {
                    HttpURLConnection h = (HttpURLConnection) new URL(s.url("/api/v1/media")).openConnection();
                    h.setConnectTimeout(3000);
                    h.setReadTimeout(3000);
                    h.setDoOutput(true);
                    h.setRequestProperty("Authorization", "Bearer " + s.token);
                    h.setRequestProperty("Content-Type", "application/json");
                    h.getOutputStream().write(body.getBytes("UTF-8"));
                    h.getResponseCode();
                    h.disconnect();
                } catch (Exception ignored) {
                    // the next poll shows whether it worked
                }
            }).start();
        }
    }

    private static void loadArt(final View v, final String id) {
        final Model.Server s = server;
        if (id.equals(artId) || s == null) return;
        artId = id;
        art = null;
        if (id.length() == 0) return;
        new Thread(() -> {
            try {
                HttpURLConnection h = (HttpURLConnection) new URL(s.url("/api/v1/media/art")).openConnection();
                h.setConnectTimeout(3000);
                h.setReadTimeout(5000);
                h.setRequestProperty("Authorization", "Bearer " + s.token);
                InputStream in = h.getInputStream();
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                in.close();
                byte[] data = out.toByteArray();
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(data, 0, data.length, o);
                o.inSampleSize = Math.max(1, Math.max(o.outWidth, o.outHeight) / 512);
                o.inJustDecodeBounds = false;
                final Bitmap bm = BitmapFactory.decodeByteArray(data, 0, data.length, o);
                v.post(() -> {
                    if (id.equals(artId)) art = bm;
                    v.invalidate();
                });
            } catch (Exception e) {
                v.post(() -> artId = "");   // try again on a later poll
            }
        }).start();
    }
}
