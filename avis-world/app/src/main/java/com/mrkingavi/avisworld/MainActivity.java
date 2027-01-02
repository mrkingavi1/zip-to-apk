package com.mrkingavi.avisworld;

import android.Manifest;
import android.app.Activity;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

public class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private WebView web;
    private ValueCallback<Uri[]> picker;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        web.getSettings().setUserAgentString(web.getSettings().getUserAgentString() + " AvisApp2");
        // Saving photos: only the app page can send; sandboxed post frames have no origin.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(web, "awSave", Collections.singleton("https://" + HOST),
                    (view, message, origin, isMainFrame, reply) -> {
                        if (isMainFrame && message.getData() != null) savePhoto(message.getData());
                    });
        }
        web.setFitsSystemWindows(true);

        final WebViewAssetLoader.AssetsPathHandler assets = new WebViewAssetLoader.AssetsPathHandler(this);
        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/media/", path -> Media.handle(this, path))
                .addPathHandler("/www/", path -> {
                    if (path.equals("index.html") && Updater.useDownloaded(this)) {
                        try {
                            return new WebResourceResponse("text/html", "utf-8", new FileInputStream(Updater.page(this)));
                        } catch (Exception ignored) {
                            // fall back to the page inside the APK
                        }
                    }
                    if (path.equals("posts.json")) return jsonResponse(Updater.posts(this));
                    if (path.equals("videos.json")) return jsonResponse(Updater.videos(this));
                    return assets.handle("www/" + path);
                }).build();

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return loader.shouldInterceptRequest(r.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                if (HOST.equals(r.getUrl().getHost()) || !r.isForMainFrame()) return false;
                if ("perm".equals(r.getUrl().getScheme())) {
                    String kind = r.getUrl().getSchemeSpecificPart().equals("audio") ? "audio" : "image";
                    requestPermissions(Media.permissions(kind), 3);
                    return true;
                }
                try {
                    if ("share".equals(r.getUrl().getScheme())) {
                        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, r.getUrl().getSchemeSpecificPart());
                        startActivity(Intent.createChooser(send, "Share"));
                    } else startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl()));
                } catch (ActivityNotFoundException ignored) {
                    // no app can open this link
                }
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (picker != null) picker.onReceiveValue(null);
                picker = callback;
                try {
                    startActivityForResult(params.createIntent(), 1);
                } catch (ActivityNotFoundException e) {
                    picker = null;
                    return false;
                }
                return true;
            }
        });

        web.setDownloadListener((url, agent, disposition, mime, length) -> savePhoto(url));
        setContentView(web);
        web.loadUrl("https://" + HOST + "/www/index.html");

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
        }

        JobScheduler jobs = getSystemService(JobScheduler.class);
        if (jobs.getPendingJob(1) == null) {
            jobs.schedule(new JobInfo.Builder(1, new ComponentName(this, CheckService.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(30 * 60 * 1000L)
                    .setPersisted(true)
                    .build());
        }

        new Thread(() -> {
            boolean updated = Updater.update(this);
            Updater.checkPosts(this);
            Updater.checkVideos(this);
            if (updated) runOnUiThread(() -> {
                Toast.makeText(this, "Avi's World updated", Toast.LENGTH_SHORT).show();
                web.reload();
            });
        }).start();
    }

    private static WebResourceResponse jsonResponse(String body) {
        return new WebResourceResponse("application/json", "utf-8",
                new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
    }

    private void savePhoto(String url) {
        if (!url.startsWith("data:image/") || !url.contains(";base64,")) return;
        String mime = url.substring(5, url.indexOf(';'));
        String ext = mime.equals("image/png") ? ".png" : mime.equals("image/webp") ? ".webp" : ".jpg";
        try {
            if (Build.VERSION.SDK_INT < 29) {
                Toast.makeText(this, "Saving photos needs Android 10 or newer", Toast.LENGTH_LONG).show();
                return;
            }
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, "avi-" + System.currentTimeMillis() + ext);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES);
            Uri to = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            try (OutputStream out = getContentResolver().openOutputStream(to)) {
                out.write(Base64.decode(url.substring(url.indexOf(',') + 1), Base64.DEFAULT));
            }
            Toast.makeText(this, "Saved to Pictures", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Could not save the photo", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (request != 3) return;
        for (int r : results) {
            if (r == PackageManager.PERMISSION_GRANTED) {
                web.evaluateJavascript("window.awPerm&&awPerm()", null);
                return;
            }
        }
        // Denied: Android may not ask again, so point to the app settings.
        Toast.makeText(this, "Allow it from Settings > Apps > Avi's World > Permissions", Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == 1 && picker != null) {
            Uri[] files = null;
            if (result == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    files = new Uri[data.getClipData().getItemCount()];
                    for (int i = 0; i < files.length; i++) files[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    files = new Uri[]{data.getData()};
                }
            }
            picker.onReceiveValue(files);
            picker = null;
        }
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.awBack?window.awBack():false", handled -> {
            if (!"true".equals(handled)) finish();
        });
    }
}
