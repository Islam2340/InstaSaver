package com.instasaver.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.Executors;

public class AppUpdater {

    public static void checkForUpdate(Activity activity, boolean manualCheck) {
        String repo = BuildConfig.GITHUB_REPO;
        if (repo == null || repo.isEmpty()) {
            if (manualCheck) {
                activity.runOnUiThread(() ->
                        Toast.makeText(activity, "Репозиторий GitHub не задан (соберите через GitHub Actions)", Toast.LENGTH_LONG).show());
            }
            return;
        }

        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                URL url = new URL("https://api.github.com/repos/" + repo + "/releases/latest");
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "InstaSaver-Android");
                conn.connect();

                if (conn.getResponseCode() != 200) {
                    if (manualCheck) {
                        activity.runOnUiThread(() ->
                                Toast.makeText(activity, "Релизы пока не найдены", Toast.LENGTH_SHORT).show());
                    }
                    return;
                }

                StringBuilder sb = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) sb.append(line);
                }

                JSONObject json = new JSONObject(sb.toString());
                String tagName = json.optString("tag_name", "");
                int remoteBuild = parseBuildNumber(tagName);

                String apkUrl = null;
                JSONArray assets = json.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject asset = assets.getJSONObject(i);
                        String name = asset.optString("name", "");
                        if (name.endsWith(".apk")) {
                            apkUrl = asset.optString("browser_download_url", "");
                            break;
                        }
                    }
                }

                if (remoteBuild > BuildConfig.VERSION_CODE && apkUrl != null && !apkUrl.isEmpty()) {
                    final String downloadUrl = apkUrl;
                    activity.runOnUiThread(() -> showUpdateDialog(activity, tagName, downloadUrl));
                } else if (manualCheck) {
                    activity.runOnUiThread(() ->
                            Toast.makeText(activity, "У вас последняя версия (" + BuildConfig.VERSION_NAME + ")", Toast.LENGTH_SHORT).show());
                }
            } catch (Exception e) {
                if (manualCheck) {
                    activity.runOnUiThread(() ->
                            Toast.makeText(activity, "Ошибка проверки обновлений: " + e.getMessage(), Toast.LENGTH_SHORT).show());
                }
            }
        });
    }

    private static int parseBuildNumber(String tag) {
        try {
            String clean = tag.replace("v", "").trim();
            String[] parts = clean.split("\\.");
            return Integer.parseInt(parts[parts.length - 1]);
        } catch (Exception e) {
            return 0;
        }
    }

    private static void showUpdateDialog(Activity activity, String newVersion, String apkUrl) {
        new AlertDialog.Builder(activity)
                .setTitle("Доступно обновление " + newVersion)
                .setMessage("Установлена версия v" + BuildConfig.VERSION_NAME + ". Скачать и установить новую версию?")
                .setPositiveButton("Обновить", (d, w) -> downloadAndInstall(activity, apkUrl))
                .setNegativeButton("Позже", null)
                .show();
    }

    private static void downloadAndInstall(Activity activity, String apkUrl) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(activity, "Разрешите установку из этого источника и повторите", Toast.LENGTH_LONG).show();
            Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(intent);
            return;
        }

        Toast.makeText(activity, "Загрузка обновления...", Toast.LENGTH_SHORT).show();
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                File apkFile = new File(activity.getCacheDir(), "update.apk");
                HttpURLConnection conn = (HttpURLConnection) new URL(apkUrl).openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", "InstaSaver-Android");
                conn.connect();

                try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(apkFile)) {
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = in.read(buf)) != -1) {
                        out.write(buf, 0, len);
                    }
                }

                activity.runOnUiThread(() -> installApk(activity, apkFile));
            } catch (Exception e) {
                activity.runOnUiThread(() ->
                        Toast.makeText(activity, "Ошибка скачивания APK: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private static void installApk(Activity activity, File apkFile) {
        Uri apkUri = FileProvider.getUriForFile(
                activity,
                activity.getPackageName() + ".fileprovider",
                apkFile
        );
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        activity.startActivity(intent);
    }
}
