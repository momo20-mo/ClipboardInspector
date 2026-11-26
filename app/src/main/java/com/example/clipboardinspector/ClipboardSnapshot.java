package com.example.clipboardinspector;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.PersistableBundle;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * One immutable view of the clipboard. Created only on an explicit user tap;
 * every screen and the exported report read from this same object.
 */
final class ClipboardSnapshot {

    final long capturedAt;
    final String managerClass;
    final String hasClipText;
    final String primaryMime;
    final String descriptionReport;
    final String deviceReport;
    final List<ItemSnapshot> items = new ArrayList<>();
    final List<String> captureErrors = new ArrayList<>();

    private ClipboardSnapshot(long capturedAt, String managerClass, String hasClipText,
                              String primaryMime, String descriptionReport,
                              String deviceReport) {
        this.capturedAt = capturedAt;
        this.managerClass = managerClass;
        this.hasClipText = hasClipText;
        this.primaryMime = primaryMime;
        this.descriptionReport = descriptionReport;
        this.deviceReport = deviceReport;
    }

    static ClipboardSnapshot capture(Context context) {
        StringBuilder desc = new StringBuilder();
        ClipboardManager manager = null;
        try {
            manager = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        } catch (Throwable t) {
            desc.append("ClipboardManager service error: ").append(Util.describe(t)).append('\n');
        }

        String managerClass = manager == null ? "NULL" : manager.getClass().getName();
        String[] hasClip = {"UNKNOWN"};
        ClipDescription description = null;
        ClipData clip = null;
        String[] primary = {null};

        if (manager != null) {
            try {
                hasClip[0] = String.valueOf(manager.hasPrimaryClip());
            } catch (Throwable t) {
                hasClip[0] = "ERROR: " + Util.describe(t);
            }
            try {
                description = manager.getPrimaryClipDescription();
            } catch (Throwable t) {
                desc.append("getPrimaryClipDescription: ").append(Util.describe(t)).append('\n');
            }
            try {
                clip = manager.getPrimaryClip();
            } catch (Throwable t) {
                desc.append("getPrimaryClip: ").append(Util.describe(t)).append('\n');
            }
            if (description == null && clip != null) {
                try {
                    description = clip.getDescription();
                    if (description != null) {
                        desc.append("Note: getPrimaryClipDescription() was NULL; ")
                                .append("using ClipData.getDescription().\n");
                    }
                } catch (Throwable t) {
                    desc.append("ClipData.getDescription: ").append(Util.describe(t)).append('\n');
                }
            }
        }

        ClipboardSnapshot snapshot = new ClipboardSnapshot(
                System.currentTimeMillis(), managerClass, hasClip[0], null,
                desc.toString(), deviceReport());

        if (description != null) {
            primary[0] = appendDescription(description, desc, snapshot.captureErrors);
        } else {
            desc.append("ClipDescription: NULL\n");
        }
        // primaryMime is final, so it is stored via a mutable holder passed to capture().
        ClipboardSnapshot result = new ClipboardSnapshot(
                snapshot.capturedAt, snapshot.managerClass, snapshot.hasClipText,
                primary[0], desc.toString(), snapshot.deviceReport);
        result.captureErrors.addAll(snapshot.captureErrors);

        if (clip == null) {
            result.captureErrors.add("ClipData: NULL (empty clipboard or foreground-focus restriction)");
            return result;
        }
        try {
            int count = clip.getItemCount();
            for (int i = 0; i < count; i++) {
                try {
                    result.items.add(ItemSnapshot.capture(i, clip.getItemAt(i)));
                } catch (Throwable t) {
                    ItemSnapshot broken = ItemSnapshot.capture(i, null);
                    broken.errors.add("Item capture failed: " + Util.describe(t));
                    result.items.add(broken);
                }
            }
        } catch (Throwable t) {
            result.captureErrors.add("ClipData item enumeration: " + Util.describe(t));
        }
        return result;
    }

    private static String appendDescription(ClipDescription description, StringBuilder b,
                                            List<String> errors) {
        b.append("\n--- ClipDescription ---\n");
        CharSequence label = null;
        try {
            label = description.getLabel();
        } catch (Throwable t) {
            errors.add("getLabel: " + Util.describe(t));
        }
        b.append("Label: ").append(label == null ? "NULL"
                : Util.preview(label.toString(), 500)).append('\n');

        int count = 0;
        try {
            count = description.getMimeTypeCount();
        } catch (Throwable t) {
            errors.add("getMimeTypeCount: " + Util.describe(t));
        }
        b.append("MIME type count: ").append(count).append('\n');
        String firstMime = null;
        for (int i = 0; i < count; i++) {
            String mime = null;
            try {
                mime = description.getMimeType(i);
                if (i == 0) {
                    firstMime = mime;
                }
            } catch (Throwable t) {
                errors.add("getMimeType(" + i + "): " + Util.describe(t));
            }
            b.append("  [").append(i).append("] ").append(Util.nullable(mime)).append('\n');
        }
        if (count == 0) {
            b.append("  (none)\n");
        }

        String[] filters = {"image/*", "text/*", "text/html"};
        for (String mime : filters) {
            try {
                b.append("hasMimeType(").append(mime).append("): ")
                        .append(description.hasMimeType(mime)).append('\n');
            } catch (Throwable t) {
                errors.add("hasMimeType(" + mime + "): " + Util.describe(t));
            }
        }
        for (String mime : filters) {
            try {
                b.append("filterMimeTypes(").append(mime).append("): ")
                        .append(Util.join(description.filterMimeTypes(mime))).append('\n');
            } catch (Throwable t) {
                errors.add("filterMimeTypes(" + mime + "): " + Util.describe(t));
            }
        }

        try {
            long timestamp = description.getTimestamp();
            b.append("Timestamp: ").append(timestamp)
                    .append(" (").append(Util.formatTimestamp(timestamp)).append(")\n");
        } catch (Throwable t) {
            errors.add("getTimestamp: " + Util.describe(t));
        }

        if (Build.VERSION.SDK_INT >= 31) {
            try {
                b.append("Classification status: ")
                        .append(description.getClassificationStatus()).append('\n');
            } catch (Throwable t) {
                errors.add("getClassificationStatus: " + Util.describe(t));
            }
            try {
                PersistableBundle extras = description.getExtras();
                if (extras == null) {
                    b.append("Extras: NULL\n");
                } else {
                    b.append("Extras: ").append(extras.size()).append(" key(s)\n");
                    Set<String> keys = extras.keySet();
                    for (String key : keys) {
                        Object value;
                        try {
                            value = extras.get(key);
                        } catch (Throwable t) {
                            value = "<error: " + Util.describe(t) + ">";
                        }
                        b.append("  ").append(key).append(" = ")
                                .append(Util.preview(String.valueOf(value), 500)).append('\n');
                    }
                }
            } catch (Throwable t) {
                errors.add("getExtras: " + Util.describe(t));
            }
        } else {
            b.append("Extras: not available before API 31\n");
        }
        return firstMime;
    }

    void inspect(Context context) {
        for (ItemSnapshot item : items) {
            try {
                if (!item.htmlNull) {
                    item.htmlAnalysis = HtmlAnalysis.analyze(item.html, item.errors);
                }
                if (!item.uriNull && item.uri != null) {
                    item.uriInspection = UriInspection.inspect(
                            context, item.uri, primaryMime, item.errors);
                }
            } catch (Throwable t) {
                item.errors.add("Item inspection failed: " + Util.describe(t));
            }
        }
    }

    private static String deviceReport() {
        StringBuilder b = new StringBuilder();
        b.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" (").append(Build.DEVICE).append("), brand=")
                .append(Build.BRAND).append('\n');
        b.append("Android: ").append(Build.VERSION.RELEASE)
                .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
        b.append("Build ID: ").append(Build.ID)
                .append(", incremental: ").append(Build.VERSION.INCREMENTAL).append('\n');
        b.append("Fingerprint: ").append(Build.FINGERPRINT).append('\n');
        return b.toString();
    }

    String toOverviewText() {
        StringBuilder b = new StringBuilder();
        b.append("=== ClipboardInspector v0.2 - Overview ===\n");
        b.append("Captured: ").append(Util.formatTimestamp(capturedAt)).append('\n');
        b.append(deviceReport).append('\n');
        b.append("ClipboardManager: ").append(managerClass).append('\n');
        b.append("hasPrimaryClip(): ").append(hasClipText).append('\n');
        b.append("ClipData items: ").append(items.size()).append('\n');
        b.append("Primary ClipDescription MIME: ").append(Util.nullable(primaryMime)).append('\n');
        b.append("\n--- ClipDescription ---\n").append(descriptionReport).append('\n');
        b.append("--- Quick status ---\n");
        for (ItemSnapshot item : items) {
            b.append("Item [").append(item.index).append("]: ");
            if (!item.htmlNull) {
                b.append("HTML_PRESENT ");
            }
            if (!item.uriNull && item.uriInspection != null) {
                b.append(Util.joinList(item.uriInspection.statuses)).append(' ');
            }
            if (item.errors.isEmpty()) {
                b.append("NO_ITEM_EXCEPTIONS");
            } else {
                b.append("EXCEPTIONS=").append(item.errors.size());
            }
            b.append('\n');
        }
        if (items.isEmpty()) {
            b.append("(no items)\n");
        }
        b.append("\nPrivacy: clipboard content, URIs and tokens stay on this device.\n");
        return b.toString();
    }

    String toContentText() {
        StringBuilder b = new StringBuilder();
        b.append("=== Content (frozen snapshot) ===\n");
        b.append("All fields of every ClipData.Item are shown independently.\n\n");
        if (items.isEmpty()) {
            b.append("(no items)\n");
        }
        for (ItemSnapshot item : items) {
            b.append(item.toContentText()).append('\n');
        }
        return b.toString();
    }

    String toHtmlText() {
        StringBuilder b = new StringBuilder();
        b.append("=== HTML Inspector ===\n");
        b.append("Full source is preserved verbatim. The preview is a sanitized text subset.\n\n");
        boolean any = false;
        for (ItemSnapshot item : items) {
            if (!item.htmlNull) {
                any = true;
                b.append(item.toHtmlText());
            }
        }
        if (!any) {
            b.append("No HTML found in this snapshot.\n");
        }
        return b.toString();
    }

    String toImageText() {
        StringBuilder b = new StringBuilder();
        b.append("=== Image Inspector ===\n\n");
        boolean any = false;
        for (ItemSnapshot item : items) {
            if (!item.uriNull) {
                any = true;
                b.append(item.toImageText());
            }
        }
        if (!any) {
            b.append("No URI found in this snapshot.\n");
        }
        return b.toString();
    }

    String toUriText() {
        StringBuilder b = new StringBuilder();
        b.append("=== URI Inspector ===\n\n");
        boolean any = false;
        for (ItemSnapshot item : items) {
            if (!item.uriNull) {
                any = true;
                b.append(item.toUriText());
            }
        }
        if (!any) {
            b.append("No URI found in this snapshot.\n");
        }
        return b.toString();
    }

    String toDiagnosticsText() {
        StringBuilder b = new StringBuilder();
        b.append("=== Diagnostics ===\n");
        b.append("Statuses are computed from ClipDescription MIME, provider MIME, ");
        b.append("file magic and BitmapFactory together.\n\n");
        for (ItemSnapshot item : items) {
            b.append(item.toDiagnosticsText());
        }
        b.append("\n--- Capture exceptions ---\n");
        if (captureErrors.isEmpty()) {
            b.append("None\n");
        } else {
            for (int i = 0; i < captureErrors.size(); i++) {
                b.append('[').append(i + 1).append("] ").append(captureErrors.get(i)).append('\n');
            }
        }
        b.append("\n--- Device / Android ---\n").append(deviceReport);
        return b.toString();
    }

    String toReport() {
        StringBuilder b = new StringBuilder(8192);
        b.append("=== ClipboardInspector v0.2 - Full Diagnostic Report ===\n");
        b.append("Generated: ").append(Util.formatTimestamp(System.currentTimeMillis())).append('\n');
        b.append("Snapshot captured: ").append(Util.formatTimestamp(capturedAt)).append('\n');
        b.append("PRIVACY WARNING: this report may contain clipboard text, HTML, ");
        b.append("content:// URIs and temporary tokens. Review before sharing.\n");
        b.append("No data was uploaded; no INTERNET permission is requested.\n\n");

        b.append("--- Device Information / Android Version ---\n").append(deviceReport).append('\n');
        b.append("--- Clipboard Metadata ---\n");
        b.append("ClipboardManager: ").append(managerClass).append('\n');
        b.append("hasPrimaryClip(): ").append(hasClipText).append('\n');
        b.append("Item count: ").append(items.size()).append('\n');
        b.append("Primary MIME: ").append(Util.nullable(primaryMime)).append('\n');
        b.append("\n--- ClipDescription ---\n").append(descriptionReport).append('\n');

        b.append("--- All ClipData Items ---\n");
        if (items.isEmpty()) {
            b.append("(none)\n");
        }
        for (ItemSnapshot item : items) {
            b.append('\n').append(item.toContentText());
            if (!item.htmlNull && item.htmlAnalysis != null) {
                b.append("\n[HTML analysis]\n").append(item.htmlAnalysis.report);
            }
            if (!item.uriNull && item.uriInspection != null) {
                b.append("\n[URI / file / image inspection]\n").append(item.uriInspection.toReport());
            }
            b.append("\n[Item diagnostics]\n").append(item.toDiagnosticsText());
            if (!item.errors.isEmpty()) {
                b.append("[Item exceptions]\n");
                for (String error : item.errors) {
                    b.append("  ").append(error).append('\n');
                }
            }
        }

        b.append("\n--- Diagnostics Summary ---\n").append(toDiagnosticsText()).append('\n');
        b.append("--- Raw Report End ---\n");
        return b.toString();
    }
}
