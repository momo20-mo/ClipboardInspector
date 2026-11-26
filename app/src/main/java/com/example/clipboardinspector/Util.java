package com.example.clipboardinspector;

import android.content.Intent;
import android.content.pm.PackageManager;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Shared, dependency-free helpers. Nothing here logs clipboard data.
 */
final class Util {

    /** Safety caps for pathological clipboard contents. */
    static final int MAX_TEXT_CHARS = 1_000_000;
    static final int MAX_HTML_CHARS = 1_000_000;
    static final int HEADER_BYTES = 64;
    static final int MAX_BASE64_BYTES = 8 * 1024 * 1024;
    static final int MAX_PREVIEW_DIMENSION = 1024;
    static final int MAX_PREVIEW_PIXELS = 1_200_000;
    static final int COPY_BUFFER = 64 * 1024;

    private Util() {
    }

    static String nullable(String value) {
        return value == null ? "NULL" : value;
    }

    /** Freezes a CharSequence into a String with a hard safety cap. */
    static String freeze(CharSequence value, int maxChars) {
        if (value == null) {
            return null;
        }
        String text = value.toString();
        if (text.length() > maxChars) {
            return text.substring(0, maxChars)
                    + "\n[TRUNCATED BY SAFETY LIMIT: original length " + text.length() + " chars]";
        }
        return text;
    }

    static int utf8Bytes(String value) {
        return value == null ? 0 : value.getBytes(StandardCharsets.UTF_8).length;
    }

    /** Single-line preview used in metadata lines; full content is stored separately. */
    static String preview(String value, int max) {
        if (value == null) {
            return "NULL";
        }
        String escaped = value
                .replace("\\", "\\\\")
                .replace("\r", "\\r")
                .replace("\n", "\\n")
                .replace("\t", "\\t");
        if (escaped.length() <= max) {
            return escaped;
        }
        return escaped.substring(0, max)
                + "... (truncated, total " + value.length() + " chars)";
    }

    static String toHex(byte[] data, int length) {
        if (data == null || length <= 0) {
            return "(none)";
        }
        int n = Math.min(length, data.length);
        StringBuilder b = new StringBuilder(n * 3);
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                b.append(' ');
            }
            int value = data[i] & 0xFF;
            if (value < 0x10) {
                b.append('0');
            }
            b.append(Integer.toHexString(value).toUpperCase(Locale.US));
        }
        return b.toString();
    }

    /** Magic-number based format detection. No MIME assumptions. */
    static String detectMagic(byte[] data, int length) {
        if (data == null || length < 2) {
            return "UNKNOWN";
        }
        int n = Math.min(length, data.length);
        if (n >= 8 && (data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N'
                && data[3] == 'G' && data[4] == 0x0D && data[5] == 0x0A
                && data[6] == 0x1A && data[7] == 0x0A) {
            return "PNG";
        }
        if (n >= 3 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8
                && (data[2] & 0xFF) == 0xFF) {
            return "JPEG";
        }
        if (n >= 6 && data[0] == 'G' && data[1] == 'I' && data[2] == 'F'
                && data[3] == '8' && (data[4] == '7' || data[4] == '9') && data[5] == 'a') {
            return "GIF";
        }
        if (n >= 12 && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
            return "WEBP";
        }
        if (n >= 4 && data[0] == '%' && data[1] == 'P' && data[2] == 'D' && data[3] == 'F') {
            return "PDF";
        }
        if (n >= 4 && data[0] == 'P' && data[1] == 'K'
                && ((data[2] & 0xFF) == 0x03 || (data[2] & 0xFF) == 0x05
                || (data[2] & 0xFF) == 0x07)
                && ((data[3] & 0xFF) == 0x04 || (data[3] & 0xFF) == 0x06
                || (data[3] & 0xFF) == 0x08)) {
            return "ZIP";
        }
        if (n >= 2 && data[0] == 'B' && data[1] == 'M') {
            return "BMP";
        }
        if (n >= 12 && data[0] == 0 && data[1] == 0 && data[2] == 0
                && (data[3] & 0xFF) == 0x18 && data[4] == 'f' && data[5] == 't'
                && data[6] == 'y' && data[7] == 'p') {
            String brand = new String(data, 8, 4, StandardCharsets.US_ASCII);
            if (brand.startsWith("heic") || brand.startsWith("heix")
                    || brand.startsWith("hevc") || brand.startsWith("hevx")) {
                return "HEIC/HEIF";
            }
            if (brand.equals("mif1") || brand.equals("msf1")) {
                return "HEIC/HEIF";
            }
        }
        if (n >= 4 && data[0] == 0 && data[1] == 0 && data[2] == 0
                && (data[3] & 0xFF) == 0x20 && n >= 12 && data[4] == 'f' && data[5] == 't'
                && data[6] == 'y' && data[7] == 'p') {
            return "HEIC/HEIF";
        }
        return "UNKNOWN";
    }

    static boolean isImageMagic(String magic) {
        return "JPEG".equals(magic) || "PNG".equals(magic) || "GIF".equals(magic)
                || "WEBP".equals(magic) || "BMP".equals(magic)
                || "HEIC/HEIF".equals(magic);
    }

    static boolean isGenericMime(String mime) {
        if (mime == null || mime.trim().isEmpty()) {
            return true;
        }
        String m = mime.toLowerCase(Locale.US);
        return m.equals("application/octet-stream") || m.equals("binary/octet-stream")
                || m.equals("application/unknown") || m.equals("*/*");
    }

    /** Normalizes jpg/jpeg and magic names so MIME comparison is meaningful. */
    static String mimeFamily(String mime) {
        if (mime == null) {
            return null;
        }
        String m = mime.trim().toLowerCase(Locale.US);
        if (m.equals("image/jpg") || m.equals("image/jpeg")) {
            return "JPEG";
        }
        if (m.equals("image/png")) {
            return "PNG";
        }
        if (m.equals("image/gif")) {
            return "GIF";
        }
        if (m.equals("image/webp")) {
            return "WEBP";
        }
        if (m.equals("image/bmp") || m.equals("image/x-ms-bmp")) {
            return "BMP";
        }
        if (m.equals("image/heic") || m.equals("image/heif")
                || m.equals("image/heic-sequence") || m.equals("image/heif-sequence")) {
            return "HEIC/HEIF";
        }
        return null;
    }

    static int sampleSize(int width, int height, int maxDimension, int maxPixels) {
        int sample = 1;
        while (width / sample > maxDimension || height / sample > maxDimension
                || (long) (width / sample) * (height / sample) > maxPixels) {
            sample *= 2;
            if (sample > 64) {
                break;
            }
        }
        return Math.max(1, sample);
    }

    static String describe(Throwable t) {
        if (t == null) {
            return "NULL";
        }
        String message = t.getMessage();
        StringBuilder b = new StringBuilder(t.getClass().getName());
        if (message != null && !message.isEmpty()) {
            b.append(": ").append(message);
        }
        Throwable cause = t.getCause();
        if (cause != null && cause != t) {
            b.append(" (cause: ").append(cause.getClass().getName());
            if (cause.getMessage() != null && !cause.getMessage().isEmpty()) {
                b.append(": ").append(cause.getMessage());
            }
            b.append(')');
        }
        return b.toString();
    }

    static String formatTimestamp(long millis) {
        if (millis <= 0) {
            return "N/A";
        }
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US)
                .format(new Date(millis));
    }

    static String formatFlags(int flags) {
        return String.format(Locale.US, "0x%08X (%d)", flags, flags);
    }

    static String describeFlags(int flags) {
        List<String> names = new ArrayList<>();
        if ((flags & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0) {
            names.add("GRANT_READ_URI_PERMISSION");
        }
        if ((flags & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0) {
            names.add("GRANT_WRITE_URI_PERMISSION");
        }
        if ((flags & Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0) {
            names.add("GRANT_PERSISTABLE_URI_PERMISSION");
        }
        if ((flags & Intent.FLAG_GRANT_PREFIX_URI_PERMISSION) != 0) {
            names.add("GRANT_PREFIX_URI_PERMISSION");
        }
        if ((flags & Intent.FLAG_ACTIVITY_NEW_TASK) != 0) {
            names.add("ACTIVITY_NEW_TASK");
        }
        if ((flags & Intent.FLAG_ACTIVITY_CLEAR_TOP) != 0) {
            names.add("ACTIVITY_CLEAR_TOP");
        }
        if ((flags & Intent.FLAG_ACTIVITY_SINGLE_TOP) != 0) {
            names.add("ACTIVITY_SINGLE_TOP");
        }
        if ((flags & Intent.FLAG_ACTIVITY_NO_HISTORY) != 0) {
            names.add("ACTIVITY_NO_HISTORY");
        }
        if ((flags & Intent.FLAG_FROM_BACKGROUND) != 0) {
            names.add("FROM_BACKGROUND");
        }
        return names.isEmpty() ? "(none of the common flags)" : joinList(names);
    }

    static String permissionToString(int permission) {
        return permission == PackageManager.PERMISSION_GRANTED ? "GRANTED" : "DENIED";
    }

    static String join(String[] values) {
        if (values == null) {
            return "NULL";
        }
        if (values.length == 0) {
            return "[]";
        }
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                b.append(", ");
            }
            b.append(values[i]);
        }
        return b.append(']').toString();
    }

    static String joinList(List<String> values) {
        if (values == null || values.isEmpty()) {
            return "(none)";
        }
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                b.append(" | ");
            }
            b.append(values.get(i));
        }
        return b.toString();
    }

    static String safeFileName(String candidate, String fallback) {
        if (candidate == null || candidate.trim().isEmpty()) {
            return fallback;
        }
        String name = candidate.trim().replace('\\', '_').replace('/', '_')
                .replace(':', '_').replace('*', '_').replace('?', '_')
                .replace('"', '_').replace('<', '_').replace('>', '_')
                .replace('|', '_');
        if (name.length() > 120) {
            name = name.substring(0, 120);
        }
        return name;
    }
}
