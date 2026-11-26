package com.example.clipboardinspector;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.text.Html;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Regex-based HTML inspection. No network, no WebView, no external resources.
 * The raw HTML is never modified in the stored snapshot; only the preview copy
 * is sanitized.
 */
final class HtmlAnalysis {

    static final int MAX_LISTED_URIS = 60;
    static final int MAX_BASE64_PREVIEWS = 3;

    final String html;
    final CharSequence safePreview;
    final List<HtmlImageInfo> base64Images = new ArrayList<>();
    final String report;

    private HtmlAnalysis(String html, CharSequence safePreview, String report) {
        this.html = html;
        this.safePreview = safePreview;
        this.report = report;
    }

    static HtmlAnalysis analyze(String html, List<String> errors) {
        String source = html == null ? "" : html;
        StringBuilder r = new StringBuilder();

        r.append("HTML present: ").append(html != null).append("\n");
        r.append("HTML chars: ").append(source.length()).append("\n");
        r.append("HTML UTF-8 bytes: ").append(Util.utf8Bytes(source)).append("\n");

        r.append("Structure tags:\n");
        String[] tags = {"html", "head", "body", "p", "div", "span", "img", "a", "table", "style"};
        for (String tag : tags) {
            r.append("  ").append(tag).append(": ").append(countTag(source, tag)).append("\n");
        }

        List<String> imgSrcs = extract(source,
                "(?is)<img\\b[^>]*?\\bsrc\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))");
        List<String> hrefs = extract(source,
                "(?is)<a\\b[^>]*?\\bhref\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))");
        List<String> backgrounds = extract(source,
                "(?is)background-image\\s*:\\s*url\\s*\\(\\s*(?:\"([^\"]*)\"|'([^']*)'|([^)]*?))\\s*\\)");

        r.append("Image count (img tags): ").append(countTag(source, "img")).append("\n");
        r.append("Link count (a tags): ").append(countTag(source, "a")).append("\n");
        r.append("data: URI occurrences: ").append(countOccurrences(source, "(?i)data:")).append("\n");

        r.append("img src (").append(imgSrcs.size()).append("):\n");
        appendList(r, imgSrcs);
        r.append("a href (").append(hrefs.size()).append("):\n");
        appendList(r, hrefs);
        r.append("CSS background-image (").append(backgrounds.size()).append("):\n");
        appendList(r, backgrounds);

        List<String> allUris = new ArrayList<>();
        allUris.addAll(imgSrcs);
        allUris.addAll(hrefs);
        allUris.addAll(backgrounds);

        r.append("URI schemes:\n");
        String[] schemes = {"http://", "https://", "content://", "file://", "data:image/", "blob:"};
        for (String scheme : schemes) {
            int count = 0;
            for (String value : allUris) {
                if (value.toLowerCase(Locale.US).startsWith(scheme.toLowerCase(Locale.US))) {
                    count++;
                }
            }
            r.append("  ").append(scheme).append(": ").append(count).append("\n");
        }

        List<String> dataUris = new ArrayList<>();
        for (String value : allUris) {
            if (value.toLowerCase(Locale.US).startsWith("data:")) {
                dataUris.add(value);
            }
        }
        r.append("data URIs in attributes (").append(dataUris.size()).append("):\n");
        appendList(r, dataUris);

        List<HtmlImageInfo> images = new ArrayList<>();
        r.append("Base64 image analysis:\n");
        boolean foundBase64 = false;
        for (String value : allUris) {
            HtmlImageInfo info = parseBase64Image(value);
            if (info == null) {
                continue;
            }
            foundBase64 = true;
            images.add(info);
            r.append("  MIME: ").append(info.mime)
                    .append(", base64 length: ").append(info.base64Length)
                    .append(", decoded bytes: ").append(info.decodedLength)
                    .append(", magic: ").append(info.magic)
                    .append(", magic valid: ").append(info.magicValid)
                    .append("\n");
            if (info.magicError != null) {
                r.append("    decode error: ").append(info.magicError).append("\n");
            }
        }
        if (!foundBase64) {
            r.append("  (none)\n");
        }

        CharSequence preview;
        try {
            String sanitized = sanitizeForPreview(source);
            preview = Html.fromHtml(sanitized, Html.FROM_HTML_MODE_LEGACY, null, null);
        } catch (Throwable t) {
            preview = "(safe preview unavailable: " + Util.describe(t) + ")";
            if (errors != null) {
                errors.add("HTML safe preview: " + Util.describe(t));
            }
        }

        r.append("Preview policy: sanitized text subset only; scripts, styles, event handlers, ");
        r.append("and resource URLs are removed. No WebView, no network, no local file access.\n");

        return new HtmlAnalysis(source, preview, r.toString());
    }

    private static HtmlImageInfo parseBase64Image(String uri) {
        Matcher m = Pattern.compile(
                "(?is)^\\s*data:image/(png|jpe?g|webp|gif)\\s*;\\s*base64\\s*,(.*)$")
                .matcher(uri == null ? "" : uri);
        if (!m.matches()) {
            return null;
        }
        String subtype = m.group(1).toLowerCase(Locale.US);
        String mime = "jpeg".equals(subtype) || "jpg".equals(subtype)
                ? "image/jpeg" : "image/" + subtype;
        String payload = m.group(2).replaceAll("\\s", "");
        if (payload.isEmpty()) {
            return null;
        }
        int base64Length = payload.length();
        int padding = 0;
        if (payload.endsWith("==")) {
            padding = 2;
        } else if (payload.endsWith("=")) {
            padding = 1;
        }
        long decodedLength = ((long) base64Length / 4L) * 3L - padding;

        HtmlImageInfo info = new HtmlImageInfo();
        info.mime = mime;
        info.base64Length = base64Length;
        info.decodedLength = decodedLength;
        info.uriPreview = Util.preview(uri, 160);

        try {
            byte[] bytes = Base64.decode(payload, Base64.DEFAULT);
            info.magic = Util.detectMagic(bytes, bytes.length);
            info.hex = Util.toHex(bytes, Math.min(Util.HEADER_BYTES, bytes.length));
            info.magicValid = isExpectedMagic(mime, info.magic);
            if (decodedLength <= Util.MAX_BASE64_BYTES && bytes.length > 0) {
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inSampleSize = Util.sampleSize(bounds.outWidth, bounds.outHeight,
                            Util.MAX_PREVIEW_DIMENSION, Util.MAX_PREVIEW_PIXELS);
                    opts.inPreferredConfig = Bitmap.Config.RGB_565;
                    info.preview = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
                    info.width = bounds.outWidth;
                    info.height = bounds.outHeight;
                }
            }
        } catch (Throwable t) {
            info.magic = "UNKNOWN";
            info.magicError = Util.describe(t);
        }
        return info;
    }

    private static boolean isExpectedMagic(String mime, String magic) {
        String family = Util.mimeFamily(mime);
        return family != null && family.equals(magic);
    }

    /** Removes anything that could execute or fetch resources in the preview. */
    private static String sanitizeForPreview(String html) {
        String s = html;
        s = s.replaceAll("(?is)<script\\b[^>]*>.*?</script\\s*>", "");
        s = s.replaceAll("(?is)<style\\b[^>]*>.*?</style\\s*>", "");
        s = s.replaceAll("(?is)<iframe\\b[^>]*>.*?</iframe\\s*>", "");
        s = s.replaceAll("(?is)<object\\b[^>]*>.*?</object\\s*>", "");
        s = s.replaceAll("(?is)<embed\\b[^>]*>", "");
        s = s.replaceAll("(?is)<link\\b[^>]*>", "");
        s = s.replaceAll("(?is)<meta\\b[^>]*>", "");
        s = s.replaceAll("(?is)\\son[a-z]+\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)", "");
        s = s.replaceAll("(?is)\\b(src|href|background|poster)\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)",
                "$1=\"#\"");
        s = s.replaceAll("(?is)url\\s*\\([^)]*\\)", "none");
        return s;
    }

    private static int countTag(String html, String tag) {
        return countOccurrences(html, "(?i)<\\s*" + Pattern.quote(tag) + "\\b[^>]*>");
    }

    private static int countOccurrences(String text, String regex) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        Matcher m = Pattern.compile(regex).matcher(text);
        int count = 0;
        while (m.find()) {
            count++;
        }
        return count;
    }

    /** Returns only group 1/2/3 of each match, deduplicated and capped. */
    private static List<String> extract(String text, String regex) {
        Set<String> unique = new LinkedHashSet<>();
        if (text == null || text.isEmpty()) {
            return new ArrayList<>();
        }
        Matcher m = Pattern.compile(regex).matcher(text);
        while (m.find() && unique.size() < MAX_LISTED_URIS) {
            for (int g = 1; g <= 3; g++) {
                String value = m.group(g);
                if (value != null && !value.trim().isEmpty()) {
                    unique.add(value.trim());
                    break;
                }
            }
        }
        return new ArrayList<>(unique);
    }

    private static void appendList(StringBuilder b, List<String> values) {
        if (values.isEmpty()) {
            b.append("  (none)\n");
            return;
        }
        for (String value : values) {
            b.append("  ").append(Util.preview(value, 300)).append("\n");
        }
    }

    static final class HtmlImageInfo {
        String mime;
        int base64Length;
        long decodedLength;
        String magic = "UNKNOWN";
        String hex;
        boolean magicValid;
        String magicError;
        String uriPreview;
        int width;
        int height;
        Bitmap preview;
    }
}
