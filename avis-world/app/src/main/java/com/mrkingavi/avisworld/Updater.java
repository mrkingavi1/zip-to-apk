package com.mrkingavi.avisworld;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.net.Uri;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** App content update and new post / notice notifications. */
final class Updater {
    private static final String WWW = "https://raw.githubusercontent.com/mrkingavi1/zip-to-apk/avis-world/"
            + "avis-world/app/src/main/assets/www/";
    private static final String BLOG = "https://mrkingavi.blogspot.com";
    private static final String FEED = BLOG + "/feeds/posts/default?alt=json&max-results=25";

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
        h.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) AvisWorld");
        if (url.startsWith("https://www.youtube.com/")) h.setRequestProperty("Cookie", "CONSENT=YES+1");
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

    private static String json(String key, JSONArray list, String error) {
        try {
            JSONObject o = new JSONObject().put(key, list);
            if (error != null) o.put("error", error);
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    private static JSONArray cached(Context c, String key) {
        try {
            return new JSONArray(prefs(c).getString(key, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    /** All blog posts and pages. Falls back to the last saved copy. */
    static String posts(Context c) {
        try {
            JSONArray all = new JSONArray();
            for (String kind : new String[]{"posts", "pages"}) {
                try {
                    int start = 1;
                    for (int page = 0; page < 10; page++) {
                        JSONArray part = new JSONObject(get(BLOG + "/feeds/" + kind
                                + "/default?alt=json&max-results=150&start-index=" + start))
                                .getJSONObject("feed").optJSONArray("entry");
                        if (part == null || part.length() == 0) break;
                        for (int i = 0; i < part.length(); i++) all.put(part.get(i));
                        start += part.length();
                    }
                } catch (Exception e) {
                    if (kind.equals("posts")) throw e; // a blog may have no page feed
                }
            }
            prefs(c).edit().putString("posts", all.toString()).apply();
            return json("entry", all, null);
        } catch (Exception e) {
            return json("entry", cached(c, "posts"), String.valueOf(e.getMessage()));
        }
    }

    private static String unescape(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&");
    }

    private static String find(String regex, String in) {
        Matcher m = Pattern.compile(regex, Pattern.DOTALL).matcher(in);
        return m.find() ? m.group(1) : null;
    }

    private static JSONArray fetchVideos(Context c) throws Exception {
        String channel = prefs(c).getString("channel", null);
        if (channel == null) {
            String html = get("https://www.youtube.com/@mrkingavi");
            channel = find("<link rel=\"canonical\" href=\"https://www\\.youtube\\.com/channel/(UC[\\w-]{22})\"", html);
            if (channel == null) channel = find("\"externalId\":\"(UC[\\w-]{22})\"", html);
            if (channel == null) throw new IOException("channel not found");
            prefs(c).edit().putString("channel", channel).apply();
        }
        String xml = get("https://www.youtube.com/feeds/videos.xml?channel_id=" + channel);
        JSONArray list = new JSONArray();
        Matcher m = Pattern.compile("<entry>(.*?)</entry>", Pattern.DOTALL).matcher(xml);
        while (m.find()) {
            String e = m.group(1);
            String id = find("<yt:videoId>([\\w-]+)</yt:videoId>", e);
            String title = find("<title>(.*?)</title>", e);
            String date = find("<published>([\\d-]{10})", e);
            if (id != null && title != null)
                list.put(new JSONObject().put("id", id).put("t", unescape(title)).put("d", date == null ? "" : date));
        }
        return list;
    }

    static String videos(Context c) {
        try {
            JSONArray list = fetchVideos(c);
            return json("video", list, null);
        } catch (Exception e) {
            return json("video", new JSONArray(), String.valueOf(e.getMessage()));
        }
    }

    static synchronized void checkVideos(Context c) {
        try {
            JSONArray list = fetchVideos(c);
            Set<String> seen = prefs(c).getStringSet("videos_seen", null);
            Set<String> now = new HashSet<>();
            if (seen != null) now.addAll(seen);
            for (int i = 0; i < list.length(); i++) {
                JSONObject v = list.getJSONObject(i);
                String id = v.getString("id");
                if (seen != null && !seen.contains(id)) videoNotification(c, id, v.getString("t"));
                now.add(id);
            }
            prefs(c).edit().putStringSet("videos_seen", now).apply();
        } catch (Exception ignored) {
            // offline: try again next time
        }
    }

    private static void videoNotification(Context c, String id, String title) {
        String link = "https://youtu.be/" + id;
        PendingIntent watch = PendingIntent.getActivity(c, id.hashCode(),
                new Intent(Intent.ACTION_VIEW, Uri.parse(link)), PendingIntent.FLAG_IMMUTABLE);
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "Mr King Avi-র নতুন ভিডিওটা দেখুন: " + title + "\n" + link);
        PendingIntent invite = PendingIntent.getActivity(c, id.hashCode() + 1,
                Intent.createChooser(send, "বন্ধুদের জানান"), PendingIntent.FLAG_IMMUTABLE);
        c.getSystemService(NotificationManager.class).notify(id.hashCode(), builder(c)
                .setSmallIcon(R.drawable.notify).setContentTitle("🎬 নতুন ভিডিও! দেখে আসুন")
                .setContentText(title).setContentIntent(watch).setAutoCancel(true)
                .addAction(new Notification.Action.Builder((Icon) null, "বন্ধুদের জানান", invite).build())
                .build());
    }

    private static Notification.Builder builder(Context c) {
        if (Build.VERSION.SDK_INT < 26) return new Notification.Builder(c);
        c.getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("updates", "Updates", NotificationManager.IMPORTANCE_DEFAULT));
        return new Notification.Builder(c, "updates");
    }

    static void notify(Context c, int id, String title, String text) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        nm.notify(id, builder(c).setSmallIcon(R.drawable.notify).setContentTitle(title).setContentText(text)
                .setContentIntent(open).setAutoCancel(true).build());
    }
}
