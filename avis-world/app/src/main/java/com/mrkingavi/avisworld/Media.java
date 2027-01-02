package com.mrkingavi.avisworld;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.Size;
import android.webkit.WebResourceResponse;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** The phone's songs and photos, served to the app page only. Nothing is uploaded. */
final class Media {
    static String[] permissions(String kind) {
        if (Build.VERSION.SDK_INT < 33) return new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
        if (kind.equals("audio")) return new String[]{Manifest.permission.READ_MEDIA_AUDIO};
        if (Build.VERSION.SDK_INT >= 34) return new String[]{Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED};
        return new String[]{Manifest.permission.READ_MEDIA_IMAGES};
    }

    private static boolean allowed(Context c, String kind) {
        for (String p : permissions(kind))
            if (c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) return true;
        return false;
    }

    private static Uri base(String kind) {
        return kind.equals("audio") ? MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
    }

    private static WebResourceResponse bytes(String mime, byte[] data) {
        return new WebResourceResponse(mime, null, new ByteArrayInputStream(data));
    }

    private static String list(Context c, String kind) throws Exception {
        JSONObject out = new JSONObject();
        JSONArray items = new JSONArray();
        out.put("items", items);
        if (!allowed(c, kind)) return out.put("denied", true).toString();
        boolean audio = kind.equals("audio");
        String[] columns = audio
                ? new String[]{"_id", "title", "artist"}
                : new String[]{"_id", "_display_name"};
        try (Cursor cursor = c.getContentResolver().query(base(kind), columns,
                audio ? "is_music != 0" : null, null,
                audio ? "title COLLATE NOCASE" : "date_added DESC")) {
            while (cursor != null && cursor.moveToNext() && items.length() < 3000) {
                JSONObject item = new JSONObject().put("id", cursor.getLong(0)).put("t", cursor.getString(1));
                if (audio) item.put("a", cursor.getString(2));
                items.put(item);
            }
        }
        return out.toString();
    }

    private static byte[] jpeg(Bitmap b) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 88, out);
        return out.toByteArray();
    }

    private static Bitmap decode(Context c, Uri uri, int max) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, o);
        }
        o.inSampleSize = 1;
        while (Math.max(o.outWidth, o.outHeight) / o.inSampleSize > max) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            return BitmapFactory.decodeStream(in, null, o);
        }
    }

    /** Paths: audio.json, images.json, audio/ID, image/ID, thumb/ID. */
    static WebResourceResponse handle(Context c, String path) {
        try {
            if (path.equals("audio.json") || path.equals("images.json")) {
                String kind = path.startsWith("audio") ? "audio" : "image";
                return bytes("application/json", list(c, kind).getBytes(StandardCharsets.UTF_8));
            }
            String[] part = path.split("/");
            String kind = part[0].equals("audio") ? "audio" : "image";
            if (!allowed(c, kind)) return null;
            Uri uri = ContentUris.withAppendedId(base(kind), Long.parseLong(part[1]));
            if (part[0].equals("thumb")) {
                Bitmap thumb = Build.VERSION.SDK_INT >= 29
                        ? c.getContentResolver().loadThumbnail(uri, new Size(240, 240), null)
                        : decode(c, uri, 480);
                return bytes("image/jpeg", jpeg(thumb));
            }
            String mime = c.getContentResolver().getType(uri);
            if (mime == null) mime = kind.equals("audio") ? "audio/mpeg" : "image/jpeg";
            // WebView cannot show some formats (for example HEIC), so convert those.
            if (kind.equals("image") && !mime.matches("image/(jpeg|png|webp|gif|bmp)"))
                return bytes("image/jpeg", jpeg(decode(c, uri, 4096)));
            // WebView applies range requests to this stream itself.
            return new WebResourceResponse(mime, null, c.getContentResolver().openInputStream(uri));
        } catch (Exception e) {
            return null;
        }
    }
}
