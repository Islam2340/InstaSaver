package com.instasaver.app;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends AppCompatActivity {

    private EditText etUrl;
    private TextView tvStatus, tvVersion;
    private WebView webView;
    private LinearLayout layoutActions, layoutPhotoAudio;
    private Button btnDownloadPhoto, btnDownloadVideo, btnDownloadWithAudio;
    private NumberPicker npDuration;

    private String detectedPhotoUrl = null;
    private String detectedVideoUrl = null;
    private String detectedDashVideoUrl = null;
    private String detectedAudioUrl = null;
    private boolean isWebExpanded = false;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // Защита от наезда на системный статус-бар (Android 15+)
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
        webView = findViewById(R.id.webView);
        layoutActions = findViewById(R.id.layoutActions);
        layoutPhotoAudio = findViewById(R.id.layoutPhotoAudio);
        btnDownloadPhoto = findViewById(R.id.btnDownloadPhoto);
        btnDownloadVideo = findViewById(R.id.btnDownloadVideo);
        btnDownloadWithAudio = findViewById(R.id.btnDownloadWithAudio);
        npDuration = findViewById(R.id.npDuration);

        tvVersion.setText("InstaSaver v" + BuildConfig.VERSION_NAME);

        npDuration.setMinValue(5);
        npDuration.setMaxValue(60);
        npDuration.setValue(15);

        setupWebView();

        findViewById(R.id.btnCheckUpdate).setOnClickListener(v ->
                AppUpdater.checkForUpdate(this, true));

        findViewById(R.id.btnLoad).setOnClickListener(v ->
                loadInstagramUrl(etUrl.getText().toString()));

        findViewById(R.id.btnToggleWeb).setOnClickListener(v -> toggleWebView());

        btnDownloadPhoto.setOnClickListener(v -> {
            if (detectedPhotoUrl != null) {
                tvStatus.setText("Сохранение фото...");
                MediaMerger.downloadDirectToGallery(this, detectedPhotoUrl, false, msg ->
                        runOnUiThread(() -> tvStatus.setText(msg)));
            }
        });

        btnDownloadVideo.setOnClickListener(v -> {
            if (detectedVideoUrl != null) {
                tvStatus.setText("Сохранение видео...");
                MediaMerger.downloadDirectToGallery(this, detectedVideoUrl, true, msg ->
                        runOnUiThread(() -> tvStatus.setText(msg)));
            } else if (detectedDashVideoUrl != null && detectedAudioUrl != null) {
                tvStatus.setText("Склейка видео + звук (DASH)...");
                MediaMerger.mergeVideoAndAudio(this, detectedDashVideoUrl, detectedAudioUrl, msg ->
                        runOnUiThread(() -> tvStatus.setText(msg)));
            } else if (detectedDashVideoUrl != null) {
                tvStatus.setText("Сохранение видео...");
                MediaMerger.downloadDirectToGallery(this, detectedDashVideoUrl, true, msg ->
                        runOnUiThread(() -> tvStatus.setText(msg)));
            }
        });

        btnDownloadWithAudio.setOnClickListener(v -> {
            if (detectedPhotoUrl != null && detectedAudioUrl != null) {
                int durationSec = npDuration.getValue();
                tvStatus.setText("Склейка фото + аудио (" + durationSec + " сек) через FFmpeg...");
                MediaMerger.mergePhotoAndAudio(this, detectedPhotoUrl, detectedAudioUrl, durationSec, msg ->
                        runOnUiThread(() -> tvStatus.setText(msg)));
            }
        });

        handleShareIntent(getIntent());
        AppUpdater.checkForUpdate(this, false);
    }

    private void toggleWebView() {
        isWebExpanded = !isWebExpanded;
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) webView.getLayoutParams();
        if (isWebExpanded) {
            params.height = 0;
            params.weight = 1f;
            webView.setAlpha(1f);
            if (webView.getUrl() == null) {
                webView.loadUrl("https://www.instagram.com/");
            }
        } else {
            params.height = 2;
            params.weight = 0f;
            webView.setAlpha(0.01f);
        }
        webView.setLayoutParams(params);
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
        settings.setUserAgentString("Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36");

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);

        webView.addJavascriptInterface(new MediaJsBridge(), "AndroidBridge");

        webView.setWebViewClient(new WebViewClient() {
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
                    private void injectMediaExtractor() {
        String js = "(function() {" +
                "function clean(u) {" +
                "  if (!u) return null;" +
                "  return u.replace(/\\\\u0026/g, '&').replace(/\\\\\\//g, '/').replace(/&amp;/g, '&');" +
                "}" +
                "function scanText(txt) {" +
                "  if (!txt) return;" +
                "  var m;" +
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
    };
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
                "  var audioRegs = [" +
                "    /"progressive_download_url"\\s*:\\s*"(https?:[^"]+)"/g," +
                "    /"fast_start_progressive_download_url"\\s*:\\s*"(https?:[^"]+)"/g," +
                "    /"audio_src"\\s*:\\s*"(https?:[^"]+)"/g" +
                "  ];" +
                "  for (var i = 0; i < audioRegs.length; i++) {" +
                "    while ((m = audioRegs[i].exec(txt)) !== null) {" +
                "      AndroidBridge.onAudioFound(clean(m[1]));" +
                "    }" +
                "  }" +
                "  var videoRegs = [" +
                "    /"video_versions"\\s*:\\s*\\[[^\\]]*?"url"\\s*:\\s*"(https?:[^"]+)"/g," +
                "    /"video_url"\\s*:\\s*"(https?:[^"]+)"/g" +
                "  ];" +
                "  for (var j = 0; j < videoRegs.length; j++) {" +
                "    while ((m = videoRegs[j].exec(txt)) !== null) {" +
                "      AndroidBridge.onVideoFound(clean(m[1]));" +
                "    }" +
                "  }" +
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
        detectedPhotoUrl = null;
        detectedVideoUrl = null;
        detectedDashVideoUrl = null;
        detectedAudioUrl = null;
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

        // Фото в высоком разрешении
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

        // Проверка видео и аудио потоков (включая DASH через efg)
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
                status.append("Фото ");
            }
            if (detectedVideoUrl != null || detectedDashVideoUrl != null) {
                btnDownloadVideo.setVisibility(View.VISIBLE);
                status.append("Видео ");
            }
            if (detectedAudioUrl != null) {
                status.append("Аудио ");
            }
            if (detectedPhotoUrl != null && detectedAudioUrl != null) {
                layoutPhotoAudio.setVisibility(View.VISIBLE);
            }

            tvStatus.setText(status.toString());
        });
    }
}
