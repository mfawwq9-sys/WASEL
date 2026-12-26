package com.abdelrahman.wasel;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Base64;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Iterator;

/**
 * واصل v3.0 — native shell.
 * UI + Firebase REST logic live in assets/index.html (Arabic RTL).
 * Bridge: HTTPS (CORS/API-key headers), image picking with compression,
 * voice recording/playback, notifications, sounds, vibration, clipboard,
 * foreground sync service. SMS verification remains a labelled demo until
 * Phone Auth/Blaze; calls use WebRTC + Firestore signalling (STUN only,
 * no TURN — see README/UI for the honest limit).
 */
public class MainActivity extends Activity {
    private WebView webView;
    private MediaRecorder recorder;
    private File recordFile;
    private long recordStart;
    private MediaPlayer player;
    private String pickMode = "chat";
    private static final int REQ_PICK = 7001;
    private static final int REQ_PERMS = 7002;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            webView = new WebView(this);
            webView.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            webView.setBackgroundColor(0xFFECE5DD);
            WebSettings s = webView.getSettings();
            s.setJavaScriptEnabled(true);
            s.setDomStorageEnabled(true);
            s.setDatabaseEnabled(true);
            s.setAllowFileAccess(true);
            s.setAllowContentAccess(true);
            s.setMediaPlaybackRequiresUserGesture(false);
            webView.addJavascriptInterface(new Bridge(), "AndroidBridge");
            webView.setWebViewClient(new WebViewClient() {
                @Override public boolean onRenderProcessGone(WebView view,
                        android.webkit.RenderProcessGoneDetail detail) {
                    view.loadUrl("file:///android_asset/index.html");
                    return true;
                }
            });
            webView.setWebChromeClient(new WebChromeClient() {
                @Override public void onPermissionRequest(final PermissionRequest req) {
                    runOnUiThread(() -> {
                        try { req.grant(req.getResources()); }
                        catch (Exception e) { try { req.deny(); } catch (Exception ignored) { } }
                    });
                }
            });
            setContentView(webView);
            webView.loadUrl("file:///android_asset/index.html");
            requestNeededPermissions();
        } catch (Throwable t) {
            showError(t);
        }
    }

    private void requestNeededPermissions() {
        if (Build.VERSION.SDK_INT < 23) return;
        java.util.ArrayList<String> need = new java.util.ArrayList<>();
        String[] perms = {Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA};
        for (String p : perms)
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!need.isEmpty())
            requestPermissions(need.toArray(new String[0]), REQ_PERMS);
    }

    private void showError(Throwable t) {
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText("حدث خطأ في تشغيل واصل.\n\nصوّر هذه الشاشة وأرسلها للمطوّر:\n\n" + t);
        tv.setTextSize(16);
        tv.setPadding(48, 48, 48, 48);
        sv.addView(tv);
        setContentView(sv);
    }

    @Override public void onBackPressed() {
        if (webView != null) {
            webView.evaluateJavascript("window.waselBack && window.waselBack()", value -> {
                if (!"true".equals(value)) moveTaskToBack(true);
            });
        } else {
            super.onBackPressed();
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK) return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            js("window.onPickedImage && window.onPickedImage("
                    + JSONObject.quote(pickMode) + ",'')");
            return;
        }
        final Uri uri = data.getData();
        new Thread(() -> {
            String b64 = "";
            try {
                Bitmap bmp;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    bmp = BitmapFactory.decodeStream(in);
                }
                if (bmp != null) {
                    int max = "profile".equals(pickMode) || "status".equals(pickMode) ? 640 : 900;
                    int w = bmp.getWidth(), h = bmp.getHeight();
                    float scale = Math.min(1f, (float) max / Math.max(w, h));
                    if (scale < 1f)
                        bmp = Bitmap.createScaledBitmap(bmp,
                                Math.round(w * scale), Math.round(h * scale), true);
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    int q = 78;
                    bmp.compress(Bitmap.CompressFormat.JPEG, q, bos);
                    while (bos.size() > 240000 && q > 35) {
                        bos.reset(); q -= 12;
                        bmp.compress(Bitmap.CompressFormat.JPEG, q, bos);
                    }
                    b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
                }
            } catch (Exception ignored) { }
            final String out = b64;
            runOnUiThread(() -> js("window.onPickedImage && window.onPickedImage("
                    + JSONObject.quote(pickMode) + "," + JSONObject.quote(out) + ")"));
        }).start();
    }

    private void js(String code) {
        if (webView != null) webView.evaluateJavascript(code, null);
    }

    public class Bridge {
        @JavascriptInterface public void toast(String msg) {
            runOnUiThread(() -> Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show());
        }

        @JavascriptInterface public void shareText(String text) {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("text/plain");
                    i.putExtra(Intent.EXTRA_TEXT, text);
                    startActivity(Intent.createChooser(i, "مشاركة الدعوة"));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "تعذّرت المشاركة: " + e.getMessage(),
                            Toast.LENGTH_LONG).show();
                }
            });
        }

        @JavascriptInterface public void copyText(String text) {
            runOnUiThread(() -> {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("واصل", text));
                    Toast.makeText(MainActivity.this, "نُسخ ✅", Toast.LENGTH_SHORT).show();
                } catch (Exception ignored) { }
            });
        }

        @JavascriptInterface public void vibrate(int ms) {
            try {
                Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                if (v == null) return;
                if (Build.VERSION.SDK_INT >= 26)
                    v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
                else v.vibrate(ms);
            } catch (Exception ignored) { }
        }

        @JavascriptInterface public void startSyncService() {
            try {
                Intent i = new Intent(MainActivity.this, SyncService.class);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
                else startService(i);
            } catch (Exception ignored) { }
        }

        @JavascriptInterface public void notify(String title, String body) {
            runOnUiThread(() -> {
                try {
                    NotificationManager nm = getSystemService(NotificationManager.class);
                    if (nm == null) return;
                    String ch = "wasel_messages";
                    if (Build.VERSION.SDK_INT >= 26
                            && nm.getNotificationChannel(ch) == null) {
                        NotificationChannel c = new NotificationChannel(
                                ch, "رسائل واصل", NotificationManager.IMPORTANCE_HIGH);
                        c.setDescription("إشعارات الرسائل الجديدة");
                        nm.createNotificationChannel(c);
                    }
                    Intent open = new Intent(MainActivity.this, MainActivity.class);
                    PendingIntent pi = PendingIntent.getActivity(MainActivity.this, 1, open,
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                    Notification.Builder b = Build.VERSION.SDK_INT >= 26
                            ? new Notification.Builder(MainActivity.this, ch)
                            : new Notification.Builder(MainActivity.this);
                    Notification n = b.setContentTitle(title)
                            .setContentText(body)
                            .setStyle(new Notification.BigTextStyle().bigText(body))
                            .setSmallIcon(android.R.drawable.sym_action_chat)
                            .setContentIntent(pi)
                            .setAutoCancel(true)
                            .build();
                    nm.notify((int) (System.currentTimeMillis() % 100000), n);
                } catch (Exception ignored) { }
            });
        }

        /** Pick + compress an image; result base64 JPEG to window.onPickedImage(mode,b64). */
        @JavascriptInterface public void pickImage(String mode) {
            pickMode = mode == null ? "chat" : mode;
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                    i.setType("image/*");
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    startActivityForResult(Intent.createChooser(i, "اختر صورة"), REQ_PICK);
                } catch (Exception e) {
                    js("window.onPickedImage && window.onPickedImage("
                            + JSONObject.quote(pickMode) + ",'')");
                }
            });
        }

        @JavascriptInterface public void startRecord() {
            runOnUiThread(() -> {
                try {
                    if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(
                            Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERMS);
                        js("window.onRecordError && window.onRecordError('mic-permission')");
                        return;
                    }
                    recordFile = new File(getCacheDir(), "wasel_voice.m4a");
                    recorder = Build.VERSION.SDK_INT >= 31
                            ? new MediaRecorder(MainActivity.this) : new MediaRecorder();
                    recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
                    recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
                    recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
                    recorder.setAudioEncodingBitRate(48000);
                    recorder.setAudioSamplingRate(22050);
                    recorder.setOutputFile(recordFile.getAbsolutePath());
                    recorder.prepare();
                    recorder.start();
                    recordStart = System.currentTimeMillis();
                    js("window.onRecordStarted && window.onRecordStarted()");
                } catch (Exception e) {
                    js("window.onRecordError && window.onRecordError("
                            + JSONObject.quote(String.valueOf(e.getMessage())) + ")");
                }
            });
        }

        @JavascriptInterface public void stopRecord() {
            new Thread(() -> {
                String b64 = "";
                long dur = Math.max(1, (System.currentTimeMillis() - recordStart) / 1000);
                try {
                    if (recorder != null) {
                        try { recorder.stop(); } catch (Exception ignored) { }
                        recorder.release(); recorder = null;
                    }
                    if (recordFile != null && recordFile.exists()) {
                        byte[] buf = new byte[(int) recordFile.length()];
                        try (FileInputStream in = new FileInputStream(recordFile)) {
                            int off = 0, r;
                            while ((r = in.read(buf, off, buf.length - off)) > 0) off += r;
                        }
                        if (buf.length > 0 && buf.length < 600000)
                            b64 = Base64.encodeToString(buf, Base64.NO_WRAP);
                    }
                } catch (Exception ignored) { }
                final String out = b64;
                runOnUiThread(() -> js("window.onRecorded && window.onRecorded("
                        + JSONObject.quote(out) + "," + dur + ")"));
            }).start();
        }

        @JavascriptInterface public void cancelRecord() {
            try {
                if (recorder != null) {
                    try { recorder.stop(); } catch (Exception ignored) { }
                    recorder.release(); recorder = null;
                }
            } catch (Exception ignored) { }
        }

        @JavascriptInterface public void playAudioB64(String b64) {
            new Thread(() -> {
                try {
                    byte[] data = Base64.decode(b64, Base64.DEFAULT);
                    File f = new File(getCacheDir(), "wasel_play.m4a");
                    try (FileOutputStream out = new FileOutputStream(f)) { out.write(data); }
                    runOnUiThread(() -> playFile(f.getAbsolutePath(), null));
                } catch (Exception ignored) { }
            }).start();
        }

        @JavascriptInterface public void playAsset(String path) {
            runOnUiThread(() -> playFile(null, path));
        }

        private void playFile(String filePath, String assetPath) {
            try {
                if (player != null) { player.release(); player = null; }
                player = new MediaPlayer();
                if (assetPath != null) {
                    android.content.res.AssetFileDescriptor afd =
                            getAssets().openFd(assetPath);
                    player.setDataSource(afd.getFileDescriptor(),
                            afd.getStartOffset(), afd.getLength());
                } else {
                    player.setDataSource(filePath);
                }
                player.setOnCompletionListener(mp -> { mp.release(); if (player == mp) player = null; });
                player.prepare();
                player.start();
            } catch (Exception ignored) { }
        }

        @JavascriptInterface public void stopAudio() {
            try { if (player != null) { player.release(); player = null; } }
            catch (Exception ignored) { }
        }

        /** SHA-256 hex, used for the phone-number discovery hash. */
        @JavascriptInterface public String sha256(String text) {
            try {
                byte[] d = MessageDigest.getInstance("SHA-256")
                        .digest(text.getBytes(StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                for (byte b : d) sb.append(String.format("%02x", b));
                return sb.toString();
            } catch (Exception e) {
                return "";
            }
        }

        private String certSha1() {
            try {
                Signature[] sigs = getPackageManager().getPackageInfo(
                        getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES)
                        .signingInfo.getApkContentsSigners();
                byte[] d = MessageDigest.getInstance("SHA-1").digest(sigs[0].toByteArray());
                StringBuilder sb = new StringBuilder();
                for (byte b : d) sb.append(String.format("%02X", b));
                return sb.toString();
            } catch (Exception e) {
                return "";
            }
        }

        /** Generic HTTPS request for the Firebase REST layer. */
        @JavascriptInterface public void http(String id, String method, String url,
                                             String headersJson, String body) {
            new Thread(() -> {
                JSONObject out = new JSONObject();
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                    c.setConnectTimeout(20000);
                    c.setReadTimeout(20000);
                    c.setRequestMethod(method);
                    c.setRequestProperty("X-Android-Package", getPackageName());
                    String cert = certSha1();
                    if (!cert.isEmpty()) c.setRequestProperty("X-Android-Cert", cert);
                    if (headersJson != null && !headersJson.isEmpty()) {
                        JSONObject h = new JSONObject(headersJson);
                        Iterator<String> keys = h.keys();
                        while (keys.hasNext()) {
                            String k = keys.next();
                            c.setRequestProperty(k, h.optString(k));
                        }
                    }
                    if (body != null && !body.isEmpty()
                            && ("POST".equals(method) || "PATCH".equals(method)
                                || "PUT".equals(method))) {
                        c.setDoOutput(true);
                        try (OutputStream os = c.getOutputStream()) {
                            os.write(body.getBytes(StandardCharsets.UTF_8));
                        }
                    }
                    int code = c.getResponseCode();
                    InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                    String resp = "";
                    if (in != null) {
                        BufferedReader r = new BufferedReader(
                                new InputStreamReader(in, StandardCharsets.UTF_8));
                        StringBuilder sb = new StringBuilder();
                        String line;
                        while ((line = r.readLine()) != null && sb.length() < 4000000) {
                            sb.append(line);
                        }
                        resp = sb.toString();
                    }
                    out.put("code", code);
                    out.put("body", resp);
                } catch (Exception e) {
                    try {
                        out.put("code", 0);
                        out.put("error", String.valueOf(e));
                    } catch (Exception ignored) { }
                }
                final String json = out.toString();
                runOnUiThread(() -> js("window.onHttp && window.onHttp("
                        + JSONObject.quote(id) + "," + JSONObject.quote(json) + ")"));
            }).start();
        }

        /** Tests the user-entered Firebase config against Firestore REST. */
        @JavascriptInterface public void testFirebase(String apiKey, String projectId, String appId) {
            new Thread(() -> {
                JSONObject out = new JSONObject();
                try {
                    String url = "https://firestore.googleapis.com/v1/projects/"
                            + URLEncoder.encode(projectId.trim(), "UTF-8")
                            + "/databases/(default)/documents?key="
                            + URLEncoder.encode(apiKey.trim(), "UTF-8") + "&pageSize=1";
                    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                    c.setConnectTimeout(12000);
                    c.setReadTimeout(12000);
                    int code = c.getResponseCode();
                    InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                    String body = "";
                    if (in != null) {
                        BufferedReader r = new BufferedReader(
                                new InputStreamReader(in, StandardCharsets.UTF_8));
                        StringBuilder sb = new StringBuilder();
                        String line;
                        while ((line = r.readLine()) != null && sb.length() < 2000) sb.append(line);
                        body = sb.toString();
                    }
                    out.put("code", code);
                    out.put("body", body);
                } catch (Exception e) {
                    try {
                        out.put("code", 0);
                        out.put("error", String.valueOf(e));
                    } catch (Exception ignored) { }
                }
                final String json = out.toString();
                runOnUiThread(() -> js("window.onFirebaseTest && window.onFirebaseTest("
                        + JSONObject.quote(json) + ")"));
            }).start();
        }
    }
}
