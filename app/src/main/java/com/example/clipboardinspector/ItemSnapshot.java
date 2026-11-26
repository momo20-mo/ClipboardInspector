package com.example.clipboardinspector;

import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** A frozen copy of one ClipData.Item plus all of its inspection results. */
final class ItemSnapshot {

    final int index;
    final boolean textNull;
    final String text;
    final boolean htmlNull;
    final String html;
    final boolean uriNull;
    final Uri uri;
    final boolean intentNull;
    final Intent intent;

    UriInspection uriInspection;
    HtmlAnalysis htmlAnalysis;
    String intentReport;
    final List<String> errors = new ArrayList<>();

    private ItemSnapshot(int index, String text, boolean textNull, String html,
                         boolean htmlNull, Uri uri, boolean uriNull,
                         Intent intent, boolean intentNull) {
        this.index = index;
        this.text = text;
        this.textNull = textNull;
        this.html = html;
        this.htmlNull = htmlNull;
        this.uri = uri;
        this.uriNull = uriNull;
        this.intent = intent;
        this.intentNull = intentNull;
    }

    static ItemSnapshot capture(int index, ClipData.Item item) {
        String text = null;
        boolean textNull = true;
        String html = null;
        boolean htmlNull = true;
        Uri uri = null;
        boolean uriNull = true;
        Intent intent = null;
        boolean intentNull = true;

        if (item == null) {
            return new ItemSnapshot(index, text, true, html, true, uri, true, intent, true);
        }
        try {
            CharSequence raw = item.getText();
            textNull = raw == null;
            text = Util.freeze(raw, Util.MAX_TEXT_CHARS);
        } catch (Throwable t) {
            text = "<ERROR: " + Util.describe(t) + ">";
        }
        try {
            CharSequence rawHtml = item.getHtmlText();
            htmlNull = rawHtml == null;
            html = Util.freeze(rawHtml, Util.MAX_HTML_CHARS);
        } catch (Throwable t) {
            html = "<ERROR: " + Util.describe(t) + ">";
        }
        try {
            uri = item.getUri();
            uriNull = uri == null;
        } catch (Throwable t) {
            uriNull = true;
        }
        try {
            intent = item.getIntent();
            intentNull = intent == null;
        } catch (Throwable t) {
            intentNull = true;
        }

        ItemSnapshot snapshot = new ItemSnapshot(index, text, textNull, html, htmlNull,
                uri, uriNull, intent, intentNull);
        snapshot.intentReport = describeIntent(intent);
        return snapshot;
    }

    private static String describeIntent(Intent intent) {
        if (intent == null) {
            return "Intent: NULL\n";
        }
        StringBuilder b = new StringBuilder();
        b.append("Action: ").append(Util.nullable(intent.getAction())).append('\n');
        b.append("Data: ").append(Util.nullable(intent.getDataString())).append('\n');
        b.append("Type: ").append(Util.nullable(intent.getType())).append('\n');
        b.append("Component: ").append(intent.getComponent() == null
                ? "NULL" : intent.getComponent().flattenToString()).append('\n');
        b.append("Package: ").append(Util.nullable(intent.getPackage())).append('\n');
        b.append("Flags: ").append(Util.formatFlags(intent.getFlags())).append('\n');
        b.append("Flag names: ").append(Util.describeFlags(intent.getFlags())).append('\n');
        Set<String> categories = intent.getCategories();
        b.append("Categories: ").append(categories == null || categories.isEmpty()
                ? "NULL" : categories).append('\n');
        Bundle extras = intent.getExtras();
        if (extras == null || extras.isEmpty()) {
            b.append("Extras: NULL\n");
        } else {
            b.append("Extras keys (").append(extras.size()).append("): ")
                    .append(extras.keySet()).append('\n');
        }
        ClipData intentClip = intent.getClipData();
        b.append("Contains ClipData: ").append(intentClip != null).append('\n');
        if (intentClip != null) {
            b.append("Nested ClipData item count: ").append(intentClip.getItemCount()).append('\n');
        }
        b.append("Intent is NOT executed by this app.\n");
        return b.toString();
    }

    boolean hasContent() {
        return !textNull || !htmlNull || !uriNull || !intentNull;
    }

    String toContentText() {
        StringBuilder b = new StringBuilder();
        b.append("--- Item [").append(index).append("] ---\n");
        b.append("Text: ").append(textNull ? "NULL" : "PRESENT").append('\n');
        if (!textNull) {
            b.append("Text chars: ").append(text.length()).append('\n');
            b.append("Text UTF-8 bytes: ").append(Util.utf8Bytes(text)).append('\n');
            b.append("Text empty: ").append(text.isEmpty()).append('\n');
            b.append("--- FULL TEXT START ---\n").append(text)
                    .append("\n--- FULL TEXT END ---\n");
        }
        b.append("HTML: ").append(htmlNull ? "NULL" : "PRESENT").append('\n');
        if (!htmlNull) {
            b.append("HTML chars: ").append(html.length()).append('\n');
            b.append("HTML UTF-8 bytes: ").append(Util.utf8Bytes(html)).append('\n');
            b.append("--- FULL HTML SOURCE START ---\n").append(html)
                    .append("\n--- FULL HTML SOURCE END ---\n");
        }
        b.append("URI: ").append(uriNull ? "NULL" : Util.nullable(uri.toString())).append('\n');
        if (!uriNull && uriInspection != null) {
            b.append("URI format: ").append(Util.isImageMagic(uriInspection.magic)
                    ? "IMAGE" : "NON-IMAGE / UNKNOWN").append('\n');
            b.append("Decode: ").append(uriInspection.decodeSuccess ? "SUCCESS" : "FAILED").append('\n');
        }
        b.append('\n').append(intentReport).append('\n');
        return b.toString();
    }

    String toHtmlText() {
        StringBuilder b = new StringBuilder();
        b.append("--- Item [").append(index).append("] HTML ---\n");
        if (htmlNull) {
            b.append("HTML: NULL (no HTML on this item)\n\n");
            return b.toString();
        }
        b.append("HTML status: HTML_PRESENT | HTML_SOURCE_VISIBLE | HTML_ANALYSIS_COMPLETED\n");
        if (htmlAnalysis != null) {
            b.append(htmlAnalysis.report).append('\n');
        }
        b.append("--- FULL HTML SOURCE START ---\n").append(html)
                .append("\n--- FULL HTML SOURCE END ---\n\n");
        return b.toString();
    }

    String toUriText() {
        StringBuilder b = new StringBuilder();
        b.append("--- Item [").append(index).append("] URI ---\n");
        if (uriNull) {
            b.append("URI: NULL\n\n");
            return b.toString();
        }
        if (uriInspection != null) {
            b.append(uriInspection.toReport()).append('\n');
        } else {
            b.append("URI inspection not available.\n\n");
        }
        return b.toString();
    }

    String toImageText() {
        StringBuilder b = new StringBuilder();
        b.append("--- Item [").append(index).append("] IMAGE ---\n");
        if (uriNull) {
            b.append("URI: NULL (no image URI on this item)\n\n");
            return b.toString();
        }
        UriInspection u = uriInspection;
        b.append("URI: ").append(Util.nullable(uri.toString())).append('\n');
        b.append("Actual format: ").append(u == null ? "UNKNOWN" : u.magic).append('\n');
        b.append("Provider MIME: ").append(u == null ? "NULL" : Util.nullable(u.providerMime)).append('\n');
        b.append("BitmapFactory.outMimeType: ")
                .append(u == null ? "NULL" : Util.nullable(u.outMimeType)).append('\n');
        if (u != null && u.decodeSuccess) {
            b.append("Bounds: ").append(u.boundsWidth).append(" x ").append(u.boundsHeight).append('\n');
            b.append("Preview: ").append(u.decodedWidth).append(" x ").append(u.decodedHeight)
                    .append(" (inSampleSize=").append(u.sampleSize).append(")\n");
        } else {
            b.append("Decode failed: ").append(u == null ? "not inspected"
                    : Util.nullable(u.decodeError)).append('\n');
        }
        b.append("Statuses: ").append(u == null ? "(none)" : Util.joinList(u.statuses)).append('\n');
        if (u != null && !u.notes.isEmpty()) {
            b.append("Notes: ").append(Util.joinList(u.notes)).append('\n');
        }
        b.append('\n');
        return b.toString();
    }

    String toDiagnosticsText() {
        StringBuilder b = new StringBuilder();
        b.append("Item [").append(index).append("]:\n");
        if (!htmlNull) {
            b.append("  HTML_PRESENT, HTML_SOURCE_VISIBLE, HTML_ANALYSIS_COMPLETED\n");
        }
        if (!uriNull && uriInspection != null) {
            b.append("  ").append(Util.joinList(uriInspection.statuses)).append('\n');
            if (!uriInspection.notes.isEmpty()) {
                for (String note : uriInspection.notes) {
                    b.append("  NOTE: ").append(note).append('\n');
                }
            }
        }
        if (!errors.isEmpty()) {
            b.append("  Item exceptions:\n");
            for (String error : errors) {
                b.append("    ").append(error).append('\n');
            }
        }
        if (!htmlNull && !uriNull && !intentNull && textNull) {
            b.append("  (item exposes multiple fields; all are shown separately)\n");
        }
        return b.toString();
    }
}
