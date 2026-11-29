package com.instasaver.app;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.webkit.CookieManager;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.ReturnCode;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.Executors;

public class MediaMerger {

    public interface Callback {
        void onResult(String message);
    }

    public static void downloadDirect(Context context, String fileUrl, boolean isVideo, String customFolderUri, Callback callback) {
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                File tempFile = new File(context.getCacheDir(), isVideo ? "temp_vid.mp4" : "temp_img.jpg");
                downloadFile(fileUrl, tempFile);
                if (!isVideo) {
                    File cleanJpg = new File(context.getCacheDir(), "clean_img.jpg");
                    if (convertToCleanJpeg(tempFile, cleanJpg)) {
                        tempFile = cleanJpg;
                    }
                }
                String savedName = saveOutputFile(context, tempFile, isVideo, customFolderUri);
                callback.onResult("Сохранено: " + savedName);
            } catch (Throwable e) {
                callback.onResult("Ошибка загрузки: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        });
    }

    public static void mergeVideoAndAudio(Context context, String videoUrl, String audioUrl, String customFolderUri, Callback callback) {
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                File vidFile = new File(context.getCacheDir(), "input_vid.mp4");
                File audFile = new File(context.getCacheDir(), "input_aud.m4a");
                File outFile = new File(context.getCacheDir(), "output_video_muxed.mp4");
                if (outFile.exists()) outFile.delete();

                downloadFile(videoUrl, vidFile);
                downloadFile(audioUrl, audFile);

                String cmd = String.format(
                        Locale.US,
                        "-y -i \"%s\" -i \"%s\" -c copy -movflags +faststart -shortest \"%s\"",
                        vidFile.getAbsolutePath(),
                        audFile.getAbsolutePath(),
                        outFile.getAbsolutePath()
                );

                FFmpegSession session = FFmpegKit.execute(cmd);
                if (ReturnCode.isSuccess(session.getReturnCode()) && outFile.exists() && outFile.length() > 0) {
                    String savedName = saveOutputFile(context, outFile, true, customFolderUri);
                    callback.onResult("Видео сохранено: " + savedName);
                } else {
                    callback.onResult("Ошибка склейки видео: " + getShortError(session.getOutput()));
                }
            } catch (Throwable e) {
                callback.onResult("Ошибка: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        });
    }

    public static void mergePhotoAndAudio(Context context, String photoUrl, String audioUrl, int startMs, int durationSec, String customFolderUri, Callback callback) {
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                File rawImg = new File(context.getCacheDir(), "raw_img.bin");
                File jpgImg = new File(context.getCacheDir(), "input_img.jpg");
                File audFile = new File(context.getCacheDir(), "input_aud.m4a");
                File outFile = new File(context.getCacheDir(), "output_merged.mp4");
                if (outFile.exists()) outFile.delete();

                downloadFile(photoUrl, rawImg);
                downloadFile(audioUrl, audFile);

                if (!convertToCleanJpeg(rawImg, jpgImg)) {
                    callback.onResult("Ошибка: не удалось декодировать фото");
                    return;
                }

                double startSec = Math.max(0, startMs) / 1000.0;
                int fadeDuration = Math.min(2, durationSec);
                int fadeStart = Math.max(0, durationSec - fadeDuration);

                // Основная команда (H.264)
                String cmdH264 = String.format(
                        Locale.US,
                        "-y -loop 1 -framerate 2 -i \"%s\" -ss %.3f -i \"%s\" " +
                        "-map 0:v:0 -map 1:a:0 -c:v libx264 -tune stillimage -r 25 -pix_fmt yuv420p " +
                        "-c:a aac -b:a 192k -t %d -af \"afade=t=out:st=%d:d=%d\" -movflags +faststart \"%s\"",
                        jpgImg.getAbsolutePath(),
                        startSec,
                        audFile.getAbsolutePath(),
                        durationSec,
                        fadeStart,
                        fadeDuration,
                        outFile.getAbsolutePath()
                );

                FFmpegSession session = FFmpegKit.execute(cmdH264);

                // Запасной вариант (MPEG4), если libx264 не сработал
                if (!ReturnCode.isSuccess(session.getReturnCode()) || !outFile.exists() || outFile.length() == 0) {
                    if (outFile.exists()) outFile.delete();
                    String cmdMpeg4 = String.format(
                            Locale.US,
                            "-y -loop 1 -framerate 2 -i \"%s\" -ss %.3f -i \"%s\" " +
                            "-map 0:v:0 -map 1:a:0 -c:v mpeg4 -q:v 3 -r 25 -pix_fmt yuv420p " +
                            "-c:a aac -b:a 192k -t %d -af \"afade=t=out:st=%d:d=%d\" -movflags +faststart \"%s\"",
                            jpgImg.getAbsolutePath(),
                            startSec,
                            audFile.getAbsolutePath(),
                            durationSec,
                            fadeStart,
                            fadeDuration,
                            outFile.getAbsolutePath()
                    );
                    session = FFmpegKit.execute(cmdMpeg4);
                }

                if (ReturnCode.isSuccess(session.getReturnCode()) && outFile.exists() && outFile.length() > 0) {
                    String savedName = saveOutputFile(context, outFile, true, customFolderUri);
                    callback.onResult("Сохранено (" + durationSec + " сек): " + savedName);
                } else {
                    callback.onResult("Ошибка FFmpeg: " + getShortError(session.getOutput()));
                }
            } catch (Throwable e) {
                callback.onResult("Ошибка: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        });
    }

    private static boolean convertToCleanJpeg(File src, File dst) {
        try {
            Bitmap bmp = BitmapFactory.decodeFile(src.getAbsolutePath());
            if (bmp == null) return false;
            int w = bmp.getWidth() & ~1;
            int h = bmp.getHeight() & ~1;
            if (w <= 0 || h <= 0) return false;
            Bitmap evenBmp = (w == bmp.getWidth() && h == bmp.getHeight())
                    ? bmp
                    : Bitmap.createScaledBitmap(bmp, w, h, true);
            try (FileOutputStream out = new FileOutputStream(dst)) {
                evenBmp.compress(Bitmap.CompressFormat.JPEG, 95, out);
            }
            if (evenBmp != bmp) evenBmp.recycle();
            bmp.recycle();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String getShortError(String output) {
        if (output == null || output.isEmpty()) return "неизвестная ошибка";
        int len = output.length();
        return len > 180 ? output.substring(len - 180).trim() : output.trim();
    }

    private static void downloadFile(String urlStr, File dest) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
        conn.setRequestProperty("Referer", "https://www.instagram.com/");
        String cookies = CookieManager.getInstance().getCookie(urlStr);
        if (cookies != null) {
            conn.setRequestProperty("Cookie", cookies);
        }
        conn.connect();
        int code = conn.getResponseCode();
        if (code >= 400) {
            throw new Exception("HTTP " + code);
        }
        try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) != -1) {
                out.write(buf, 0, len);
            }
        }
        if (dest.length() == 0) {
            throw new Exception("Пустой файл");
        }
    }

    private static String saveOutputFile(Context context, File file, boolean isVideo, String customFolderUri) throws Exception {
        String fileName = "IG_" + System.currentTimeMillis() + (isVideo ? ".mp4" : ".jpg");
        String mimeType = isVideo ? "video/mp4" : "image/jpeg";

        if (customFolderUri != null && !customFolderUri.isEmpty()) {
            Uri treeUri = Uri.parse(customFolderUri);
            String treeDocId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId);
            Uri createdUri = DocumentsContract.createDocument(
                    context.getContentResolver(),
                    parentDocUri,
                    mimeType,
                    fileName
            );
            if (createdUri == null) throw new Exception("Нет доступа к выбранной папке");
            try (InputStream in = new FileInputStream(file);
                 OutputStream out = context.getContentResolver().openOutputStream(createdUri)) {
                copyStream(in, out);
            }
            return fileName;
        }

        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mimeType);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                isVideo ? Environment.DIRECTORY_MOVIES + "/InstaSaver"
                        : Environment.DIRECTORY_PICTURES + "/InstaSaver");

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        }

        Uri collection = isVideo
                ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;

        Uri uri = context.getContentResolver().insert(collection, values);
        if (uri == null) throw new Exception("Не удалось создать файл в MediaStore");

        try (InputStream in = new FileInputStream(file);
             OutputStream out = context.getContentResolver().openOutputStream(uri)) {
            copyStream(in, out);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            context.getContentResolver().update(uri, done, null, null);
        }
        return fileName;
    }

    private static void copyStream(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[8192];
        int len;
        while ((len = in.read(buf)) != -1) {
            out.write(buf, 0, len);
        }
    }
}
