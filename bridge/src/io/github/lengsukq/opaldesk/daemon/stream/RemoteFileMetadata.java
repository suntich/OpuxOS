package io.github.lengsukq.opaldesk.daemon.stream;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.Base64;
import java.util.Collections;
import java.util.Locale;

final class RemoteFileMetadata {
    private RemoteFileMetadata() {}

    static String guessMimeType(String fileName) {
        String ext = extractExtension(fileName);
        switch (ext) {
            case "jpg":
            case "jpeg":
                return "image/jpeg";
            case "png":
                return "image/png";
            case "gif":
                return "image/gif";
            case "webp":
                return "image/webp";
            case "heic":
            case "heif":
                return "image/heif";
            case "mp4":
            case "m4v":
                return "video/mp4";
            case "mkv":
                return "video/x-matroska";
            case "mov":
                return "video/quicktime";
            case "webm":
                return "video/webm";
            case "mp3":
                return "audio/mpeg";
            case "flac":
                return "audio/flac";
            case "wav":
                return "audio/wav";
            case "m4a":
            case "aac":
                return "audio/mp4";
            case "ogg":
            case "opus":
                return "audio/ogg";
            case "pdf":
                return "application/pdf";
            case "txt":
            case "md":
            case "log":
                return "text/plain";
            case "json":
                return "application/json";
            case "xml":
                return "application/xml";
            case "html":
            case "htm":
                return "text/html";
            case "zip":
                return "application/zip";
            case "apk":
            case "apks":
            case "apkm":
            case "xapk":
                return "application/vnd.android.package-archive";
            default:
                return "application/octet-stream";
        }
    }

    static String extractExtension(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot >= name.length() - 1) return "";
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    static OpalCastProtocol.FileOpResponseMsg errorResponse(
            int requestId, String op, String path, String error) {
        return new OpalCastProtocol.FileOpResponseMsg(
                requestId, op, false, error, path, Collections.emptyList(), null, 0L, "");
    }

    static String safeErrorMessage(Throwable t) {
        String m = (t != null) ? t.getMessage() : null;
        return (m != null && !m.trim().isEmpty()) ? m.trim() : (t != null ? t.getClass().getSimpleName() : "error");
    }

    static String encodeAndroidThumbnail(File imageFile, int maxEdgePx, int maxBase64Bytes) {
        Bitmap bmp = null;
        Bitmap scaled = null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(imageFile.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return "";

            int sampleSize = 1;
            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            while (maxDim / (sampleSize * 2) >= maxEdgePx) {
                sampleSize *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sampleSize;
            bmp = BitmapFactory.decodeFile(imageFile.getAbsolutePath(), opts);
            if (bmp == null) return "";

            int w = bmp.getWidth();
            int h = bmp.getHeight();
            int curMax = Math.max(w, h);
            Bitmap target = bmp;
            if (curMax > maxEdgePx) {
                float ratio = maxEdgePx / (float) curMax;
                int sw = Math.max(1, Math.round(w * ratio));
                int sh = Math.max(1, Math.round(h * ratio));
                scaled = Bitmap.createScaledBitmap(bmp, sw, sh, true);
                target = scaled;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream(8192);
            for (int quality : new int[]{75, 55, 35}) {
                bos.reset();
                target.compress(Bitmap.CompressFormat.JPEG, quality, bos);
                String b64 = Base64.getEncoder().encodeToString(bos.toByteArray());
                if (b64.length() <= maxBase64Bytes) {
                    return b64;
                }
            }
            return "";
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (scaled != null && scaled != bmp && !scaled.isRecycled()) scaled.recycle();
            if (bmp != null && !bmp.isRecycled()) bmp.recycle();
        }
    }

}
