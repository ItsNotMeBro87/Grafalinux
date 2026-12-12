package org.grafalinux.monitor;

import android.graphics.*;
import android.os.SystemClock;
import android.text.TextPaint;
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
    private static final HashMap<String, RectF[]> hits = new HashMap<String, RectF[]>();   // 5 buttons, then the bar
    private static final String[] ACTIONS = {"shuffle", "previous", "playpause", "next", "repeat"};
    private static Bitmap art;
    private static String artId = "";
    private static boolean allowed, canSeek, moving, shadow;
    private static double length, seekPos;
    private static long seekUntil, stamp;
    private static JSONObject last;
    private static String seekId;
    private static int accent = 0xFF333333;
    private static Bitmap soft;

    static void draw(View v, Canvas c, Model.Widget wd, float l, float t, float r, float b, JSONObject m, int color) {
        float d = v.getResources().getDisplayMetrics().density, w = r - l, h = b - t;
        hits.remove(wd.id);
        moving = false;
        shadow = wd.mediaBg != 0;
        if (m == null || !m.optBoolean("active")) {
            line(c, m == null ? "No data" : "Nothing playing", l, r, (t + b) / 2, Math.min(14 * d, h / 3), color, true);
            return;
        }
        if (m != last) {
            last = m;
            stamp = SystemClock.uptimeMillis();
        }
        if (shadow) color = Color.WHITE;
        allowed = m.optBoolean("control");
        canSeek = m.optBoolean("can_seek");
        length = m.optDouble("length_s", 0);
        loadArt(v, m.optString("art"));
        boolean playing = m.optBoolean("playing");
        int show = wd.mediaShow;
        RectF[] hit = new RectF[6];
        for (int i = 0; i < 6; i++) hit[i] = new RectF();
        hits.put(wd.id, hit);

        boolean withArt = (show & 1) != 0;
        if (withArt && w < 130 * d && h < 130 * d) {             // tiny: art with play / pause on it
            art(c, l, t, w, h);
            if ((show & 64) != 0) {
                float s = Math.min(w, h) * 0.5f;
                hit[2].set(l + (w - s) / 2, t + (h - s) / 2, l + (w + s) / 2, t + (h + s) / 2);
                p.setColor(0x99000000);
                c.drawOval(hit[2], p);
                icon(c, hit[2], 2, playing, m, Color.WHITE);
            }
            return;
        }
        String[] text = {(show & 2) != 0 ? m.optString("title") : "", (show & 4) != 0 ? m.optString("artist") : "",
                (show & 8) != 0 ? m.optString("album") : ""};
        int buttons = 0;                                         // bit i = button i, in screen order
        int[] bits = {256, 32, 64, 128, 512};
        for (int i = 0; i < 5; i++) if ((show & bits[i]) != 0) buttons |= 1 << i;
        int count = Integer.bitCount(buttons);
        boolean bar = (show & 16) != 0 && length > 0;
        boolean rest = count > 0 || bar || (text[0] + text[1] + text[2]).length() > 0;
        if (!rest) {
            if (withArt) art(c, l, t, w, h);
            return;
        }
        boolean wide = withArt && w > h * 1.5f;
        float x = wide ? l + Math.min(h, w * 0.42f) + 10 * d : l;
        float ts = Math.max(10 * d, Math.min(18 * d, h * (wide ? 0.11f : 0.06f)));
        float bs = count == 0 ? 0 : Math.min(ts * 2.1f, (r - x) / (count + 0.4f));
        float room = h - (withArt && !wide ? Math.min(w, h) * 0.3f : 0);
        float textH, barH;
        int drop = 0;
        while (true) {                                           // small boxes lose the least useful parts first
            textH = 0;
            for (int i = 0; i < 3; i++) if (text[i].length() > 0) textH += (i == 0 ? 1.4f : 1.15f) * ts;
            barH = bar ? ts * 1.5f : 0;
            if (textH + barH + bs * 1.4f <= room || drop > 3) break;
            if (drop == 0) text[2] = "";
            else if (drop == 1) text[1] = "";
            else if (drop == 2) bar = false;
            else if (count > 0) text[0] = "";
            drop++;
        }
        float need = textH + barH + bs * 1.4f;
        float top = t, bottom = b;
        if (withArt && wide) {
            art(c, l, t, x - l - 10 * d, h);
        } else if (withArt) {
            float ah = Math.max(0, Math.min(w, h - need - 4 * d));
            art(c, l, t, w, ah);
            top = t + ah + 4 * d;
        } else {
            top = t + Math.max(0, (h - need) / 2);
            bottom = top + Math.min(h, need);
        }
        float y = top;
        for (int i = 0; i < 3; i++) {
            if (text[i].length() == 0) continue;
            float size = i == 0 ? ts : ts * 0.85f;
            y += (i == 0 ? 1.2f : 1.15f) * ts;
            line(c, text[i], x, r, y, size, color, !withArt);
        }
        if (bar) {
            float py = bottom - 4 * d;
            boolean held = wd.id.equals(seekId) && SystemClock.uptimeMillis() < seekUntil;
            double pos = held ? seekPos : m.optDouble("position_s", 0)
                    + (playing ? Math.min(5000, SystemClock.uptimeMillis() - stamp) / 1000.0 : 0);
            pos = Math.max(0, Math.min(length, pos));
            float px = x + (r - x) * (float) (pos / length);
            p.setColor(0x55FFFFFF);
            c.drawRect(x, py, r, py + 3 * d, p);
            p.setColor(color);
            c.drawRect(x, py, px, py + 3 * d, p);
            if (allowed && canSeek) c.drawCircle(px, py + 1.5f * d, 5 * d, p);
            hit[5].set(x, py - 14 * d, r, py + 14 * d);
            line(c, time(pos), x, r, py - 6 * d, ts * 0.7f, color, false);
            String end = time(length);
            tp.setTextSize(ts * 0.7f);
            c.drawText(end, r - tp.measureText(end), py - 6 * d, tp);
        }
        if (count > 0) {
            float space = bottom - barH - y;
            float cy = y + Math.max(bs * 0.65f, space / 2);       // buttons sit in the middle of what is left
            float bx = (x + r) / 2 - (count + ((buttons & 4) != 0 ? 0.3f : 0)) * bs / 2;
            for (int i = 0; i < 5; i++) {
                if ((buttons & (1 << i)) == 0) continue;
                float s = i == 2 ? bs * 1.3f : bs;
                hit[i].set(bx, cy - s / 2, bx + s, cy + s / 2);
                icon(c, hit[i], i, playing, m, allowed ? color : (color & 0x00FFFFFF) | 0x55000000);
                bx += s;
            }
        }
        if (moving) v.postInvalidateDelayed(40);
        else if (bar && playing) v.postInvalidateDelayed(500);
    }

    static void background(Canvas c, RectF r, float radius, int mode) {
        if (mode == 0 || art == null || last == null || !last.optBoolean("active")) return;
        Path clip = new Path();
        clip.addRoundRect(r, radius, radius, Path.Direction.CW);
        c.save();
        c.clipPath(clip);
        p.setColor(mode == 1 ? accent : Color.WHITE);
        if (mode == 1) {
            c.drawRect(r, p);
        } else {                                                 // blurred cover, centre cropped, then shaded
            float k = Math.max(r.width() / soft.getWidth(), r.height() / soft.getHeight());
            float hw = soft.getWidth() * k / 2, hh = soft.getHeight() * k / 2;
            p.setFilterBitmap(true);
            c.drawBitmap(soft, null, new RectF(r.centerX() - hw, r.centerY() - hh, r.centerX() + hw, r.centerY() + hh), p);
        }
        p.setShader(new LinearGradient(0, r.top, 0, r.bottom, 0x55000000, 0xBB000000, Shader.TileMode.CLAMP));
        p.setColor(Color.BLACK);
        c.drawRect(r, p);
        p.setShader(null);
        c.restore();
    }

    static boolean onBar(String id, float x, float y) {
        RectF[] hit = hits.get(id);
        return hit != null && allowed && canSeek && hit[5].contains(x, y);
    }

    static void seek(String id, float x, boolean done) {
        RectF[] hit = hits.get(id);
        if (hit == null || hit[5].width() <= 0) return;
        seekId = id;
        seekPos = length * Math.max(0, Math.min(1, (x - hit[5].left) / hit[5].width()));
        seekUntil = SystemClock.uptimeMillis() + (done ? 1500 : 60000);
        if (done) send("{\"action\":\"seek\",\"position_s\":" + seekPos + "}");
    }

    static void cancelSeek() {
        seekUntil = 0;
    }

    private static String time(double s) {
        int n = (int) s;
        return n / 60 + ":" + (n % 60 < 10 ? "0" : "") + n % 60;
    }

    private static void line(Canvas c, String s, float l, float r, float y, float size, int color, boolean center) {
        tp.setTextSize(size);
        tp.setColor(color);
        if (shadow) tp.setShadowLayer(size * 0.2f, 0, 1, Color.BLACK);
        else tp.clearShadowLayer();
        float width = tp.measureText(s), box = r - l;
        if (width <= box) {
            c.drawText(s, center ? l + (box - width) / 2 : l, y, tp);
            return;
        }
        moving = true;
        float step = width + size * 2, speed = size * 2;         // pixels per second
        long cycle = 1500 + (long) (step / speed * 1000);
        float off = Math.max(0, SystemClock.uptimeMillis() % cycle - 1500) * speed / 1000;
        c.save();
        c.clipRect(l, y - size * 1.2f, r, y + size * 0.5f);
        c.drawText(s, l - off, y, tp);
        c.drawText(s, l - off + step, y, tp);
        c.restore();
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

    private static void icon(Canvas c, RectF r, int which, boolean playing, JSONObject m, int color) {
        float x = r.centerX(), y = r.centerY(), u = r.width() * 0.2f;
        p.setColor(color);
        p.setStrokeWidth(u * 0.3f);
        if (which == 0 || which == 4) {
            boolean on = which == 0 ? m.optBoolean("shuffle")
                    : "Track".equals(m.optString("loop")) || "Playlist".equals(m.optString("loop"));
            if (!on) p.setAlpha(Color.alpha(color) / 2);
            p.setStyle(Paint.Style.STROKE);
            if (which == 0) {
                for (int k = -1; k <= 1; k += 2) {
                    c.drawLine(x - u, y + k * u * 0.7f, x + u, y - k * u * 0.7f, p);
                    c.drawLine(x + u, y - k * u * 0.7f, x + u * 0.4f, y - k * u * 0.7f, p);
                    c.drawLine(x + u, y - k * u * 0.7f, x + u, y - k * u * 0.15f, p);
                }
            } else {
                c.drawArc(new RectF(x - u, y - u, x + u, y + u), 30, 300, false, p);
                c.drawLine(x + u * 0.9f, y - u * 0.5f, x + u * 0.9f, y - u * 1.1f, p);
                c.drawLine(x + u * 0.9f, y - u * 0.5f, x + u * 0.3f, y - u * 0.5f, p);
                if ("Track".equals(m.optString("loop"))) c.drawLine(x, y - u * 0.45f, x, y + u * 0.45f, p);
            }
            p.setStyle(Paint.Style.FILL);
            return;
        }
        if (which == 2) {
            p.setStyle(Paint.Style.STROKE);
            c.drawCircle(x, y, r.width() * 0.44f, p);
            p.setStyle(Paint.Style.FILL);
            if (playing) {
                c.drawRect(x - u * 0.8f, y - u, x - u * 0.25f, y + u, p);
                c.drawRect(x + u * 0.25f, y - u, x + u * 0.8f, y + u, p);
                return;
            }
        }
        float dir = which == 1 ? -1 : 1;
        Path path = new Path();
        path.moveTo(x - dir * u * 0.8f, y - u);
        path.lineTo(x + dir * u * 0.8f, y);
        path.lineTo(x - dir * u * 0.8f, y + u);
        path.close();
        c.drawPath(path, p);
        if (which != 2) c.drawRect(x + dir * u * 0.8f - u * 0.2f, y - u, x + dir * u * 0.8f + u * 0.2f, y + u, p);
    }

    static void tap(final View v, String id, float x, float y) {
        RectF[] hit = hits.get(id);
        final Model.Server s = server;
        if (hit == null || s == null) return;
        for (int i = 0; i < 5; i++) {
            if (!hit[i].contains(x, y)) continue;
            if (!allowed) {
                Toast.makeText(v.getContext(), "Tick \"Media control\" for this phone on the PC", Toast.LENGTH_LONG).show();
                return;
            }
            send("{\"action\":\"" + ACTIONS[i] + "\"}");
        }
    }

    private static void send(final String body) {
        final Model.Server s = server;
        if (s == null) return;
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

    /** Average of the cover, weighted towards its colourful pixels and kept dark enough for white text. */
    private static int accentOf(Bitmap b) {
        float[] hsv = new float[3];
        float rs = 0, gs = 0, bs = 0, n = 0;
        for (int x = 0; x < b.getWidth(); x += 2) {
            for (int y = 0; y < b.getHeight(); y += 2) {
                int px = b.getPixel(x, y);
                Color.colorToHSV(px, hsv);
                float k = 0.05f + hsv[1] * hsv[2];
                rs += Color.red(px) * k;
                gs += Color.green(px) * k;
                bs += Color.blue(px) * k;
                n += k;
            }
        }
        Color.colorToHSV(Color.rgb((int) (rs / n), (int) (gs / n), (int) (bs / n)), hsv);
        hsv[2] = Math.min(hsv[2], 0.6f);
        return Color.HSVToColor(hsv);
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
                    if (id.equals(artId) && bm != null) {
                        art = bm;
                        soft = Bitmap.createScaledBitmap(bm, 48, Math.max(1, 48 * bm.getHeight() / bm.getWidth()), true);
                        accent = accentOf(soft);
                    }
                    v.invalidate();
                });
            } catch (Exception e) {
                v.post(() -> artId = "");   // try again on a later poll
            }
        }).start();
    }
}
