package com.instasaver.app;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends AppCompatActivity {

    private static final String PREFS_NAME = "instasaver_prefs";
    private static final String KEY_FOLDER_URI = "folder_uri";

    private EditText etUrl;
    private TextView tvStatus, tvVersion, tvFolder;
    private WebView webView;
    private ScrollView scrollContent;
    private LinearLayout layoutActions, layoutPhotoAudio;
    private ImageView ivPreview;
    private ProgressBar pbAudioPreview;
    private Button btnDownloadPhoto, btnDownloadVideo, btnDownloadWithAudio, btnPreviewAudio;
    private NumberPicker npDuration;

    private String detectedPhotoUrl = null;
    private String detectedVideoUrl = null;
    private String detectedDashVideoUrl = null;
    private String detectedAudioUrl = null;
    private int detectedAudioStartMs = 0;
    private String previewLoadedUrl = null;

    private boolean isWebExpanded = false;
    private boolean isBusy = false;
    private MediaPlayer mediaPlayer = null;
    private int previewStartPosMs = 0;
    private int previewDurationMs = 10000;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable previewTickRunnable = new Runnable() {
        @Override
        public void run() {
            if (mediaPlayer == null) return;
            try {
                if (!mediaPlayer.isPlaying()) return;
                int currentPos = mediaPlayer.getCurrentPosition();
                int elapsedMs = Math.max(0, currentPos - previewStartPosMs);

                if (elapsedMs >= previewDurationMs) {
                    stopAudioPreview();
                    return;
                }

                pbAudioPreview.setProgress(elapsedMs);

                // Плавное затухание звука в последние 2 секунды, как в итоговом MP4
                int remainingMs = previewDurationMs - elapsedMs;
                int fadeMs = Math.min(2000, previewDurationMs);
                if (remainingMs < fadeMs && fadeMs > 0) {
                    float vol = Math.max(0f, remainingMs / (float) fadeMs);
                    mediaPlayer.setVolume(vol, vol);
                } else {
                    mediaPlayer.setVolume(1f, 1f);
                }

                int elapsedSec = elapsedMs / 1000;
                int totalSec = previewDurationMs / 1000;
                btnPreviewAudio.setText("⏹ Стоп (" + elapsedSec + " / " + totalSec + " сек)");

                handler.postDelayed(this, 100);
            } catch (Exception ignored) {
                stopAudioPreview();
            }
        }
    };

    private ActivityResultLauncher<Uri> folderPickerLauncher;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        View rootLayout = findViewById(R.id.rootLayout);
        final int pad = (int) (16 * getResources().getDisplayMetrics().density);
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout, (v, windowInsets) -> {
            Insets insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(pad + insets.left, pad + insets.top, pad + insets.right, pad + insets.bottom);
            return windowInsets;
        });

        etUrl = findViewById(R.id.etUrl);
        tvStatus = findViewById(R.id.tvStatus);
        tvVersion = findViewById(R.id.tvVersion);
        tvFolder = findViewById(R.id.tvFolder);
        webView = findViewById(R.id.webView);
        scrollContent = findViewById(R.id.scrollContent);
        layoutActions = findViewById(R.id.layoutActions);
        layoutPhotoAudio = findViewById(R.id.layoutPhotoAudio);
        ivPreview = findViewById(R.id.ivPreview);
        pbAudioPreview = findViewById(R.id.pbAudioPreview);
        btnPreviewAudio = findViewById(R.id.btnPreviewAudio);
        btnDownloadPhoto = findViewById(R.id.btnDownloadPhoto);
        btnDownloadVideo = findViewById(R.id.btnDownloadVideo);
        btnDownloadWithAudio = findViewById(R.id.btnDownloadWithAudio);
        npDuration = findViewById(R.id.npDuration);

        tvVersion.setText("InstaSaver v" + BuildConfig.VERSION_NAME);

        npDuration.setMinValue(5);
        npDuration.setMaxValue(60);
        npDuration.setValue(10);
        npDuration.setFormatter(value -> value + " сек");
        npDuration.setOnValueChangedListener((picker, oldVal, newVal) -> {
            picker.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            if (mediaPlayer != null) {
                previewDurationMs = newVal * 1000;
                pbAudioPreview.setMax(previewDurationMs);
            } else {
                updatePreviewButtonIdleText();
            }
        });

        folderPickerLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenDocumentTree(),
                uri -> {
                    if (uri != null) {
                        int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                        getContentResolver().takePersistableUriPermission(uri, flags);
                        saveFolderUri(uri.toString());
                        updateFolderLabel();
                        Toast.makeText(this, "Папка сохранена", Toast.LENGTH_SHORT).show();
                    }
                }
        );

        updateFolderLabel();
        setupWebView();

        findViewById(R.id.btnCheckUpdate).setOnClickListener(v ->
                AppUpdater.checkForUpdate(this, true));

        findViewById(R.id.btnLoad).setOnClickListener(v ->
                loadInstagramUrl(etUrl.getText().toString()));

        findViewById(R.id.btnToggleWeb).setOnClickListener(v -> toggleWebView());

        findViewById(R.id.btnPickFolder).setOnClickListener(v ->
                folderPickerLauncher.launch(null));

        findViewById(R.id.btnOpenFolder).setOnClickListener(v -> openSaveFolder());

        btnPreviewAudio.setOnClickListener(v -> toggleAudioPreview());

        btnDownloadPhoto.setOnClickListener(v -> {
            if (detectedPhotoUrl != null) {
                isBusy = true;
                tvStatus.setText("Сохранение фото...");
                MediaMerger.downloadDirect(this, detectedPhotoUrl, false, getSavedFolderUri(), msg ->
                        runOnUiThread(() -> showFinishStatus(msg)));
            }
        });

        btnDownloadVideo.setOnClickListener(v -> {
            String folderUri = getSavedFolderUri();
            if (detectedVideoUrl != null) {
                isBusy = true;
                tvStatus.setText("Сохранение видео...");
                MediaMerger.downloadDirect(this, detectedVideoUrl, true, folderUri, msg ->
                        runOnUiThread(() -> showFinishStatus(msg)));
            } else if (detectedDashVideoUrl != null && detectedAudioUrl != null) {
                isBusy = true;
                tvStatus.setText("Склейка видео + звук (DASH)...");
                MediaMerger.mergeVideoAndAudio(this, detectedDashVideoUrl, detectedAudioUrl, folderUri, msg ->
                        runOnUiThread(() -> showFinishStatus(msg)));
            } else if (detectedDashVideoUrl != null) {
                isBusy = true;
                tvStatus.setText("Сохранение видео...");
                MediaMerger.downloadDirect(this, detectedDashVideoUrl, true, folderUri, msg ->
                        runOnUiThread(() -> showFinishStatus(msg)));
            }
        });

        btnDownloadWithAudio.setOnClickListener(v -> {
            if (detectedPhotoUrl != null && detectedAudioUrl != null) {
                stopAudioPreview();
                isBusy = true;
                int durationSec = npDuration.getValue();
                tvStatus.setText("Склейка фото + аудио (" + durationSec + " сек)...");
                MediaMerger.mergePhotoAndAudio(
                        this,
                        detectedPhotoUrl,
                        detectedAudioUrl,
                        detectedAudioStartMs,
                        durationSec,
                        getSavedFolderUri(),
                        msg -> runOnUiThread(() -> showFinishStatus(msg))
                );
            }
        });

        handleShareIntent(getIntent());
        AppUpdater.checkForUpdate(this, false);
    }

    private void showFinishStatus(String msg) {
        isBusy = false;
        tvStatus.setText(msg);
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    private void updatePreviewButtonIdleText() {
        int durSec = npDuration.getValue();
        int startSec = detectedAudioStartMs / 1000;
        if (startSec > 0) {
            btnPreviewAudio.setText("▶ Предпросмотр (" + durSec + " сек, старт с " + startSec + "с)");
        } else {
            btnPreviewAudio.setText("▶ Предпросмотр (" + durSec + " сек)");
        }
    }

    @Override
    protected void onDestroy() {
        stopAudioPreview();
        super.onDestroy();
    }

    private void saveFolderUri(String uriStr) {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        prefs.edit().putString(KEY_FOLDER_URI, uriStr).apply();
    }

    private String getSavedFolderUri() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        return prefs.getString(KEY_FOLDER_URI, null);
    }

    private void updateFolderLabel() {
        String uriStr = getSavedFolderUri();
        if (uriStr == null) {
            tvFolder.setText("Папка: Галерея / InstaSaver");
        } else {
            try {
                String decoded = URLDecoder.decode(uriStr, "UTF-8");
                int idx = decoded.lastIndexOf(':');
                String shortPath = idx >= 0 ? decoded.substring(idx + 1) : decoded;
                tvFolder.setText("Папка: " + shortPath);
            } catch (Exception e) {
                tvFolder.setText("Папка: выбрана пользователем");
            }
        }
    }

    private void openSaveFolder() {
        String uriStr = getSavedFolderUri();
        if (uriStr != null) {
            try {
                Uri treeUri = Uri.parse(uriStr);
                String docId = DocumentsContract.getTreeDocumentId(treeUri);
                Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                Intent intent = new Intent(Intent.ACTION_VIEW);
                intent.setDataAndType(docUri, DocumentsContract.Document.MIME_TYPE_DIR);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
                return;
            } catch (Exception ignored) {
            }
        }
        try {
            Intent gallery = new Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
            startActivity(gallery);
        } catch (Exception e) {
            Toast.makeText(this, "Не удалось открыть папку", Toast.LENGTH_SHORT).show();
        }
    }

    private void toggleAudioPreview() {
        if (mediaPlayer != null) {
            stopAudioPreview();
            return;
        }
        if (detectedAudioUrl == null) return;
        previewDurationMs = npDuration.getValue() * 1000;
        btnPreviewAudio.setText("⏳ Загрузка предпросмотра...");
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                MediaPlayer mp = new MediaPlayer();
                mp.setAudioAttributes(new AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build());
                mp.setDataSource(detectedAudioUrl);
                mp.setOnPreparedListener(player -> {
                    int startPos = (detectedAudioStartMs > 0 && detectedAudioStartMs < player.getDuration())
                            ? detectedAudioStartMs : 0;
                    previewStartPosMs = startPos;
                    if (startPos > 0) {
                        player.seekTo(startPos);
                    }
                    player.setVolume(1f, 1f);
                    player.start();
                    runOnUiThread(() -> {
                        pbAudioPreview.setMax(previewDurationMs);
                        pbAudioPreview.setProgress(0);
                        pbAudioPreview.setVisibility(View.VISIBLE);
                        handler.removeCallbacks(previewTickRunnable);
                        handler.post(previewTickRunnable);
                    });
                });
                mp.setOnCompletionListener(player -> runOnUiThread(this::stopAudioPreview));
                mp.setOnErrorListener((player, what, extra) -> {
                    runOnUiThread(() -> {
                        stopAudioPreview();
                        Toast.makeText(this, "Не удалось воспроизвести аудио", Toast.LENGTH_SHORT).show();
                    });
                    return true;
                });
                mediaPlayer = mp;
                mp.prepareAsync();
            } catch (Exception e) {
                runOnUiThread(() -> {
                    stopAudioPreview();
                    Toast.makeText(this, "Ошибка аудио: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void stopAudioPreview() {
        handler.removeCallbacks(previewTickRunnable);
        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) mediaPlayer.stop();
                mediaPlayer.release();
            } catch (Exception ignored) {
            }
            mediaPlayer = null;
        }
        pbAudioPreview.setProgress(0);
        pbAudioPreview.setVisibility(View.GONE);
        updatePreviewButtonIdleText();
    }

    private void loadPreviewImage(String url) {
        if (url == null || url.equals(previewLoadedUrl)) return;
        previewLoadedUrl = url;
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                conn.connect();
                try (InputStream in = conn.getInputStream()) {
                    Bitmap bmp = BitmapFactory.decodeStream(in);
                    if (bmp != null) {
                        runOnUiThread(() -> {
                            ivPreview.setImageBitmap(bmp);
                            ivPreview.setVisibility(View.VISIBLE);
                        });
                    }
                }
            } catch (Exception ignored) {
            }
        });
    }

    private void toggleWebView() {
        isWebExpanded = !isWebExpanded;
        LinearLayout.LayoutParams webParams = (LinearLayout.LayoutParams) webView.getLayoutParams();
        LinearLayout.LayoutParams scrollParams = (LinearLayout.LayoutParams) scrollContent.getLayoutParams();
        if (isWebExpanded) {
            scrollContent.setVisibility(View.GONE);
            scrollParams.weight = 0f;
            webParams.height = 0;
            webParams.weight = 1f;
            webView.setAlpha(1f);
            if (webView.getUrl() == null) {
                webView.loadUrl("https://www.instagram.com/");
            }
        } else {
            scrollContent.setVisibility(View.VISIBLE);
            scrollParams.weight = 1f;
            webParams.height = 2;
            webParams.weight = 0f;
            webView.setAlpha(0.01f);
        }
        scrollContent.setLayoutParams(scrollParams);
        webView.setLayoutParams(webParams);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleShareIntent(intent);
    }

    private void handleShareIntent(Intent intent) {
        if (Intent.ACTION_SEND.equals(intent.getAction()) && "text/plain".equals(intent.getType())) {
            String sharedText = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (sharedText != null) {
                String url = extractUrl(sharedText);
                if (url != null) {
                    etUrl.setText(url);
                    loadInstagramUrl(url);
                }
            }
        }
    }

    private String extractUrl(String text) {
        Matcher m = Pattern.compile("https?://\\S+").matcher(text);
        return m.find() ? m.group() : null;
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void setupWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setUserAgentString("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36");

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);

        webView.addJavascriptInterface(new MediaJsBridge(), "AndroidBridge");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    return true;
                }
                return false;
            }

            @Nullable
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                inspectNetworkUrl(url);
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (url != null && url.contains("instagram.com")) {
                    injectMediaExtractor();
                    handler.postDelayed(() -> injectMediaExtractor(), 1500);
                    handler.postDelayed(() -> injectMediaExtractor(), 3500);
                }
            }
        });
    }

    private void injectMediaExtractor() {
        String js = "(function() {" +
                "function clean(u) {" +
                "  if (!u) return null;" +
                "  return u.replace(/\\\\u0026/g, '&').replace(/\\\\\\//g, '/').replace(/&amp;/g, '&');" +
                "}" +
                "function scanText(txt) {" +
                "  if (!txt) return;" +
                "  var m;" +
                "  var startMatch = /\\x22audio_asset_start_time_in_ms\\x22\\s*:\\s*(\\d+)/.exec(txt);" +
                "  if (startMatch && parseInt(startMatch[1], 10) > 0) {" +
                "    AndroidBridge.onAudioStartMs(parseInt(startMatch[1], 10));" +
                "  } else {" +
                "    var hlMatch = /\\x22highlight_start_times_in_ms\\x22\\s*:\\s*\\[\\s*(\\d+)/.exec(txt);" +
                "    if (hlMatch && parseInt(hlMatch[1], 10) > 0) {" +
                "      AndroidBridge.onAudioStartMs(parseInt(hlMatch[1], 10));" +
                "    }" +
                "  }" +
                "  var audioRegs = [" +
                "    /\\x22progressive_download_url\\x22\\s*:\\s*\\x22(https?:[^\\x22]+)\\x22/g," +
                "    /\\x22fast_start_progressive_download_url\\x22\\s*:\\s*\\x22(https?:[^\\x22]+)\\x22/g," +
                "    /\\x22audio_src\\x22\\s*:\\s*\\x22(https?:[^\\x22]+)\\x22/g" +
                "  ];" +
                "  for (var i = 0; i < audioRegs.length; i++) {" +
                "    while ((m = audioRegs[i].exec(txt)) !== null) {" +
                "      AndroidBridge.onAudioFound(clean(m[1]));" +
                "    }" +
                "  }" +
                "  var videoRegs = [" +
                "    /\\x22video_versions\\x22\\s*:\\s*\\[[^\\]]*?\\x22url\\x22\\s*:\\s*\\x22(https?:[^\\x22]+)\\x22/g," +
                "    /\\x22video_url\\x22\\s*:\\s*\\x22(https?:[^\\x22]+)\\x22/g" +
                "  ];" +
                "  for (var j = 0; j < videoRegs.length; j++) {" +
                "    while ((m = videoRegs[j].exec(txt)) !== null) {" +
                "      AndroidBridge.onVideoFound(clean(m[1]));" +
                "    }" +
                "  }" +
                "}" +
                "function shortcodeToId(code) {" +
                "  try {" +
                "    var alpha = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_';" +
                "    var id = BigInt(0);" +
                "    for (var i = 0; i < code.length; i++) {" +
                "      var idx = alpha.indexOf(code[i]);" +
                "      if (idx < 0) return null;" +
                "      id = id * BigInt(64) + BigInt(idx);" +
                "    }" +
                "    return id.toString();" +
                "  } catch(e) { return null; }" +
                "}" +
                "function fetchPostApi() {" +
                "  var m = location.pathname.match(/\\/(p|reel|reels|tv)\\/([A-Za-z0-9_-]+)/);" +
                "  if (!m) return;" +
                "  var code = m[2];" +
                "  if (window.__lastFetchedCode === code) return;" +
                "  window.__lastFetchedCode = code;" +
                "  var mediaId = shortcodeToId(code);" +
                "  var headers = { 'x-ig-app-id': '936619743392459', 'x-requested-with': 'XMLHttpRequest' };" +
                "  if (mediaId) {" +
                "    fetch('/api/v1/media/' + mediaId + '/info/', { credentials: 'include', headers: headers })" +
                "      .then(function(r) { return r.text(); })" +
                "      .then(function(txt) {" +
                "        scanText(txt);" +
                "        try {" +
                "          var obj = JSON.parse(txt);" +
                "          var item = obj && obj.items && obj.items[0];" +
                "          if (item) {" +
                "            if (item.image_versions2 && item.image_versions2.candidates && item.image_versions2.candidates[0]) {" +
                "              AndroidBridge.onPhotoFound(item.image_versions2.candidates[0].url);" +
                "            }" +
                "            if (item.video_versions && item.video_versions[0]) {" +
                "              AndroidBridge.onVideoFound(item.video_versions[0].url);" +
                "            }" +
                "          }" +
                "        } catch(e) {}" +
                "      }).catch(function(){});" +
                "  }" +
                "  fetch('/p/' + code + '/?__a=1&__d=dis', { credentials: 'include', headers: headers })" +
                "    .then(function(r) { return r.text(); })" +
                "    .then(scanText).catch(function(){});" +
                "}" +
                "if (!window.__instaHooked) {" +
                "  window.__instaHooked = true;" +
                "  var origFetch = window.fetch;" +
                "  window.fetch = function() {" +
                "    return origFetch.apply(this, arguments).then(function(res) {" +
                "      try { res.clone().text().then(scanText); } catch(e) {}" +
                "      return res;" +
                "    });" +
                "  };" +
                "  var origOpen = XMLHttpRequest.prototype.open;" +
                "  XMLHttpRequest.prototype.open = function() {" +
                "    this.addEventListener('load', function() {" +
                "      try { if (typeof this.responseText === 'string') scanText(this.responseText); } catch(e) {}" +
                "    });" +
                "    return origOpen.apply(this, arguments);" +
                "  };" +
                "}" +
                "fetchPostApi();" +
                "document.querySelectorAll('script').forEach(function(s) { scanText(s.textContent); });" +
                "document.querySelectorAll('video').forEach(function(v) {" +
                "  if (v.src && v.src.indexOf('http') === 0) AndroidBridge.onVideoFound(v.src);" +
                "  v.querySelectorAll('source').forEach(function(src) {" +
                "    if (src.src && src.src.indexOf('http') === 0) AndroidBridge.onVideoFound(src.src);" +
                "  });" +
                "});" +
                "document.querySelectorAll('audio').forEach(function(a) {" +
                "  if (a.src && a.src.indexOf('http') === 0) AndroidBridge.onAudioFound(a.src);" +
                "});" +
                "})();";
        webView.evaluateJavascript(js, null);
    }

    public class MediaJsBridge {
        @JavascriptInterface
        public void onPhotoFound(String url) {
            if (url != null && url.startsWith("http")) {
                detectedPhotoUrl = url;
                updateUiMediaFound();
            }
        }

        @JavascriptInterface
        public void onAudioStartMs(int ms) {
            if (ms > 0) {
                detectedAudioStartMs = ms;
                runOnUiThread(() -> {
                    if (mediaPlayer == null) {
                        updatePreviewButtonIdleText();
                    }
                });
            }
        }

        @JavascriptInterface
        public void onAudioFound(String url) {
            if (url != null && url.startsWith("http") && detectedAudioUrl == null) {
                detectedAudioUrl = stripByteRange(url);
                updateUiMediaFound();
            }
        }

        @JavascriptInterface
        public void onVideoFound(String url) {
            if (url != null && url.startsWith("http") && detectedVideoUrl == null) {
                detectedVideoUrl = stripByteRange(url);
                updateUiMediaFound();
            }
        }
    }

    private void loadInstagramUrl(String url) {
        if (url == null || !url.contains("instagram.com")) {
            Toast.makeText(this, "Нужна ссылка на Instagram", Toast.LENGTH_SHORT).show();
            return;
        }
        stopAudioPreview();
        isBusy = false;
        detectedPhotoUrl = null;
        detectedVideoUrl = null;
        detectedDashVideoUrl = null;
        detectedAudioUrl = null;
        detectedAudioStartMs = 0;
        previewLoadedUrl = null;
        ivPreview.setImageDrawable(null);
        ivPreview.setVisibility(View.GONE);
        pbAudioPreview.setVisibility(View.GONE);
        btnPreviewAudio.setVisibility(View.GONE);
        layoutActions.setVisibility(View.GONE);
        btnDownloadPhoto.setVisibility(View.GONE);
        btnDownloadVideo.setVisibility(View.GONE);
        layoutPhotoAudio.setVisibility(View.GONE);

        tvStatus.setText("Загрузка поста и поиск медиа...");
        webView.loadUrl(url.trim());
    }

    private String stripByteRange(String url) {
        return url.replaceAll("([&?])bytestart=\\d+", "$1")
                .replaceAll("([&?])byteend=\\d+", "$1")
                .replaceAll("&+", "&")
                .replace("?&", "?")
                .replaceAll("[&?]$", "");
    }

    private String decodeEfg(String url) {
        try {
            Matcher m = Pattern.compile("[?&]efg=([^&]+)").matcher(url);
            if (m.find()) {
                String encoded = URLDecoder.decode(m.group(1), "UTF-8");
                byte[] decoded = Base64.decode(encoded, Base64.DEFAULT);
                return new String(decoded, StandardCharsets.UTF_8).toLowerCase();
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private void inspectNetworkUrl(String url) {
        if (!url.contains("cdninstagram.com") && !url.contains("fbcdn.net")) return;

        if ((url.contains(".jpg") || url.contains(".webp"))
                && !url.contains("s150x150")
                && !url.contains("s320x320")
                && !url.contains("p150x150")
                && !url.contains("profile_pic")
                && detectedPhotoUrl == null) {
            detectedPhotoUrl = url;
            updateUiMediaFound();
            return;
        }

        if (url.contains(".mp4") || url.contains(".m4a")) {
            String efg = decodeEfg(url);
            String cleanUrl = stripByteRange(url);

            boolean isAudio = url.contains(".m4a")
                    || url.contains("audio")
                    || efg.contains("audio")
                    || efg.contains("heaac")
                    || efg.contains("aac");

            if (isAudio) {
                if (detectedAudioUrl == null) {
                    detectedAudioUrl = cleanUrl;
                    updateUiMediaFound();
                }
            } else {
                boolean isDash = efg.contains("dash") || url.contains("bytestart=");
                if (isDash) {
                    if (detectedDashVideoUrl == null) {
                        detectedDashVideoUrl = cleanUrl;
                        updateUiMediaFound();
                    }
                } else {
                    if (detectedVideoUrl == null) {
                        detectedVideoUrl = cleanUrl;
                        updateUiMediaFound();
                    }
                }
            }
        }
    }

    private void updateUiMediaFound() {
        runOnUiThread(() -> {
            layoutActions.setVisibility(View.VISIBLE);
            StringBuilder status = new StringBuilder("Найдено: ");

            if (detectedPhotoUrl != null) {
                btnDownloadPhoto.setVisibility(View.VISIBLE);
                loadPreviewImage(detectedPhotoUrl);
                status.append("Фото ");
            }
            if (detectedVideoUrl != null || detectedDashVideoUrl != null) {
                btnDownloadVideo.setVisibility(View.VISIBLE);
                status.append("Видео ");
            }
            if (detectedAudioUrl != null) {
                btnPreviewAudio.setVisibility(View.VISIBLE);
                if (mediaPlayer == null) {
                    updatePreviewButtonIdleText();
                }
                status.append("Аудио ");
            }
            if (detectedPhotoUrl != null && detectedAudioUrl != null) {
                layoutPhotoAudio.setVisibility(View.VISIBLE);
            }

            if (!isBusy) {
                tvStatus.setText(status.toString());
            }
        });
    }
}
