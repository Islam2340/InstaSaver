package com.instasaver.app;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.webkit.CookieManager;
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
    private String detectedAudioUrl = null;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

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

        findViewById(R.id.btnToggleWeb).setOnClickListener(v -> {
            if (webView.getVisibility() == View.VISIBLE) {
                webView.setVisibility(View.GONE);
            } else {
                webView.setVisibility(View.VISIBLE);
                if (webView.getUrl() == null) {
                    webView.loadUrl("https://www.instagram.com/");
                }
            }
        });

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

        // Автоматическая тихая проверка обновлений при запуске
        AppUpdater.checkForUpdate(this, false);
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

    @SuppressLint("SetJavaScriptEnabled")
    private void setupWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setUserAgentString("Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36");

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
            @Nullable
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                inspectMediaUrl(url);
                return super.shouldInterceptRequest(view, request);
            }
        });
    }

    private void loadInstagramUrl(String url) {
        if (url == null || !url.contains("instagram.com")) {
            Toast.makeText(this, "Нужна ссылка на Instagram", Toast.LENGTH_SHORT).show();
            return;
        }
        detectedPhotoUrl = null;
        detectedVideoUrl = null;
        detectedAudioUrl = null;
        layoutActions.setVisibility(View.GONE);
        btnDownloadPhoto.setVisibility(View.GONE);
        btnDownloadVideo.setVisibility(View.GONE);
        layoutPhotoAudio.setVisibility(View.GONE);

        tvStatus.setText("Загрузка поста и поиск медиа...");
        webView.loadUrl(url.trim());
    }

    private void inspectMediaUrl(String url) {
        if (!url.contains("cdninstagram.com") && !url.contains("fbcdn.net")) return;

        if ((url.contains(".jpg") || url.contains(".webp"))
                && !url.contains("s150x150")
                && !url.contains("s320x320")
                && !url.contains("profile_pic")
                && detectedPhotoUrl == null) {
            detectedPhotoUrl = url;
            updateUiMediaFound();
        }

        if ((url.contains(".m4a") || (url.contains(".mp4") && url.contains("audio")))
                && detectedAudioUrl == null) {
            detectedAudioUrl = url;
            updateUiMediaFound();
        } else if (url.contains(".mp4") && !url.contains("audio") && detectedVideoUrl == null) {
            detectedVideoUrl = url;
            updateUiMediaFound();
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
            if (detectedVideoUrl != null) {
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
