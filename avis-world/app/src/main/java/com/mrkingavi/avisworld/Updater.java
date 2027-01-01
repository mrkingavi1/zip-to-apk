package com.mrkingavi.avisworld;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/** App content update and new post / notice notifications. */
final class Updater {
    private static final String WWW = "https://raw.githubusercontent.com/mrkingavi1/zip-to-apk/avis-world/"
            + "avis-world/app/src/main/assets/www/";
    private static final String FEED = "https://mrkingavi.blogspot.com/feeds/posts/default?alt=json&max-results=25";

    static File page(Context c) { return new File(c.getFilesDir(), "index.html"); }

    private static byte[] read(InputStream in) throws IOException {
        try (InputStream s = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = s.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static String get(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(10000);
        h.setReadTimeout(15000);
        h.setUseCaches(false);
        try {
            if (h.getResponseCode() != 200) throw new IOException("HTTP " + h.getResponseCode());
            return new String(read(h.getInputStream()), StandardCharsets.UTF_8);
        } finally {
            h.disconnect();
        }
    }

    private static int bundled(Context c) throws IOException {
        return Integer.parseInt(new String(read(c.getAssets().open("www/version.txt")), StandardCharsets.UTF_8).trim());
    }

    /** True when a downloaded page is newer than the one inside the APK. */
    static boolean useDownloaded(Context c) {
        try {
            return page(c).isFile() && prefs(c).getInt("version", 0) > bundled(c);
        } catch (Exception e) {
            return false;
        }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("aw", Context.MODE_PRIVATE); }

    /** Returns true if a new app page was saved. Call off the main thread. */
    static synchronized boolean update(Context c) {
        try {
            int remote = Integer.parseInt(get(WWW + "version.txt").trim());
            if (remote <= Math.max(bundled(c), prefs(c).getInt("version", 0))) return false;
            String html = get(WWW + "index.html");
            if (!html.contains("Avi's World") || !html.trim().endsWith("</html>")) return false;
            File tmp = new File(c.getFilesDir(), "index.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(html.getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(page(c))) return false;
            prefs(c).edit().putInt("version", remote).apply();
            return true;
        } catch (Exception e) {
            return false; // offline or server problem: keep the current page
        }
    }

    static synchronized void checkPosts(Context c) {
        try {
            JSONArray list = new JSONObject(get(FEED)).getJSONObject("feed").optJSONArray("entry");
            if (list == null) list = new JSONArray();
            Set<String> seen = prefs(c).getStringSet("seen", null);
            Set<String> now = new HashSet<>();
            if (seen != null) now.addAll(seen);
            for (int i = 0; i < list.length(); i++) {
                JSONObject e = list.getJSONObject(i);
                String id = e.getJSONObject("id").getString("$t");
                if (seen != null && !seen.contains(id)) {
                    boolean notice = false;
                    JSONArray labels = e.optJSONArray("category");
                    for (int j = 0; labels != null && j < labels.length(); j++)
                        notice |= "notice".equalsIgnoreCase(labels.getJSONObject(j).optString("term"));
                    notify(c, id.hashCode(), notice ? "Notice" : "New post", e.getJSONObject("title").optString("$t"));
                }
                now.add(id);
            }
            // The first run only records what already exists.
            prefs(c).edit().putStringSet("seen", now).apply();
        } catch (Exception ignored) {
            // offline: try again next time
        }
    }

    static void notify(Context c, int id, String title, String text) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel("updates", "Updates", NotificationManager.IMPORTANCE_DEFAULT));
            b = new Notification.Builder(c, "updates");
        } else {
            b = new Notification.Builder(c);
        }
        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        nm.notify(id, b.setSmallIcon(R.drawable.notify).setContentTitle(title).setContentText(text)
                .setContentIntent(open).setAutoCancel(true).build());
    }
}
