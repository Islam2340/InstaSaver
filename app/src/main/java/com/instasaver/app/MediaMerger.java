package com.instasaver.app;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.CookieManager;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.ReturnCode;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.Executors;

public class MediaMerger {

    public interface Callback {
        void onResult(String message);
    }

    public static void downloadDirectToGallery(Context context, String fileUrl, boolean isVideo, Callback callback) {
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                File tempFile = new File(context.getCacheDir(), isVideo ? "temp_vid.mp4" : "temp_img.jpg");
                downloadFile(fileUrl, tempFile);
                saveToGallery(context, tempFile, isVideo);
                callback.onResult(isVideo ? "Видео сохранено в Галерею!" : "Фото сохранено в Галерею!");
            } catch (Exception e) {
                callback.onResult("Ошибка загрузки: " + e.getMessage());
            }
        });
    }

    public static void mergeVideoAndAudio(Context context, String videoUrl, String audioUrl, Callback callback) {
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                File vidFile = new File(context.getCacheDir(), "input_vid.mp4");
                File audFile = new File(context.getCacheDir(), "input_aud.m4a");
                File outFile = new File(context.getCacheDir(), "output_video_muxed.mp4");

                downloadFile(videoUrl, vidFile);
                downloadFile(audioUrl, audFile);

                String cmd = String.format(
                        "-y -i \"%s\" -i \"%s\" -c copy -shortest \"%s\"",
                        vidFile.getAbsolutePath(),
                        audFile.getAbsolutePath(),
                        outFile.getAbsolutePath()
                );

                FFmpegKit.executeAsync(cmd, session -> {
                    if (ReturnCode.isSuccess(session.getReturnCode())) {
                        try {
                            saveToGallery(context, outFile, true);
                            callback.onResult("Видео со звуком сохранено в Галерею!");
                        } catch (Exception e) {
                            callback.onResult("Ошибка сохранения: " + e.getMessage());
                        }
                    } else {
                        callback.onResult("Ошибка склейки видео: " + session.getFailStackTrace());
                    }
                });
            } catch (Exception e) {
                callback.onResult("Ошибка: " + e.getMessage());
            }
        });
    }

    public static void mergePhotoAndAudio(Context context, String photoUrl, String audioUrl, int durationSec, Callback callback) {
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                File imgFile = new File(context.getCacheDir(), "input_img.jpg");
                File audFile = new File(context.getCacheDir(), "input_aud.m4a");
                File outFile = new File(context.getCacheDir(), "output_merged.mp4");

                downloadFile(photoUrl, imgFile);
                downloadFile(audioUrl, audFile);

                int fadeDuration = Math.min(2, durationSec);
                int fadeStart = Math.max(0, durationSec - fadeDuration);

                String cmd = String.format(
                        "-y -loop 1 -i \"%s\" -i \"%s\" " +
                        "-c:v libx264 -tune stillimage -vf \"scale=trunc(iw/2)*2:trunc(ih/2)*2\" " +
                        "-pix_fmt yuv420p -c:a aac -b:a 192k " +
                        "-t %d -af \"afade=t=out:st=%d:d=%d\" -shortest \"%s\"",
                        imgFile.getAbsolutePath(),
                        audFile.getAbsolutePath(),
                        durationSec,
                        fadeStart,
                        fadeDuration,
                        outFile.getAbsolutePath()
                );

                FFmpegKit.executeAsync(cmd, session -> {
                    if (ReturnCode.isSuccess(session.getReturnCode())) {
                        try {
                            saveToGallery(context, outFile, true);
                            callback.onResult("Готово! Фото с аудио (" + durationSec + " сек) сохранено в Галерею.");
                        } catch (Exception e) {
                            callback.onResult("Ошибка сохранения: " + e.getMessage());
                        }
                    } else {
                        callback.onResult("Ошибка FFmpeg: " + session.getFailStackTrace());
                    }
                });
            } catch (Exception e) {
                callback.onResult("Ошибка: " + e.getMessage());
            }
        });
    }

    private static void downloadFile(String urlStr, File dest) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36");
        String cookies = CookieManager.getInstance().getCookie(urlStr);
        if (cookies != null) {
            conn.setRequestProperty("Cookie", cookies);
        }
        conn.connect();
        try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) != -1) {
                out.write(buf, 0, len);
            }
        }
    }

    private static void saveToGallery(Context context, File file, boolean isVideo) throws Exception {
        ContentValues values = new ContentValues();
        String fileName = "IG_" + System.currentTimeMillis() + (isVideo ? ".mp4" : ".jpg");
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
        values.put(MediaStore.MediaColumns.MIME_TYPE, isVideo ? "video/mp4" : "image/jpeg");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                isVideo ? Environment.DIRECTORY_MOVIES + "/InstaSaver"
                        : Environment.DIRECTORY_PICTURES + "/InstaSaver");

        Uri collection = isVideo
                ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;

        Uri uri = context.getContentResolver().insert(collection, values);
        if (uri == null) throw new Exception("Не удалось создать файл в MediaStore");

        try (InputStream in = new FileInputStream(file);
             OutputStream out = context.getContentResolver().openOutputStream(uri)) {
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) != -1) {
                out.write(buf, 0, len);
            }
        }
    }
}
