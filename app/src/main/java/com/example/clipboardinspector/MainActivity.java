package com.example.clipboardinspector;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.UriPermission;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.os.Process;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Reads the current system clipboard and prints its raw metadata.
 *
 * Design rules:
 *  - Only runs after an explicit button tap.
 *  - Never modifies the clipboard, except the explicit "Copy Report" action,
 *    which asks for confirmation first.
 *  - Never uploads or persists clipboard content.
 *  - Never requests permissions.
 */
public class MainActivity extends Activity {

    private static final String STATE_REPORT = "report";
    private static final int MAX_TEXT_PREVIEW = 300;
    private static final int MAX_VALUE_PREVIEW = 500;
    private static final int MAX_URI_LENGTH = 1000;

    private TextView output;
    private Button readButton;
    private Button copyButton;
    private String report = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        final int pad = dp(16);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        root.setBackgroundColor(Color.WHITE);

        TextView title = new TextView(this);
        title.setText(R.string.app_title);
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.BLACK);
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText(R.string.hint);
        hint.setTextSize(12);
        hint.setTextColor(Color.DKGRAY);
        hint.setPadding(0, dp(4), 0, dp(12));
        root.addView(hint);

        readButton = new Button(this);
        readButton.setText(R.string.read_clipboard);
        root.addView(readButton, matchWrap());

        copyButton = new Button(this);
        copyButton.setText(R.string.copy_report);
        LinearLayout.LayoutParams copyParams = matchWrap();
        copyParams.topMargin = dp(4);
        root.addView(copyButton, copyParams);

        TextView warning = new TextView(this);
        warning.setText(R.string.copy_warning);
        warning.setTextSize(11);
        warning.setTextColor(Color.rgb(176, 0, 32));
        warning.setPadding(0, dp(4), 0, dp(8));
        root.addView(warning);

        output = new TextView(this);
        output.setTextSize(12);
        output.setTypeface(Typeface.MONOSPACE);
        output.setTextIsSelectable(true);
        output.setTextColor(Color.BLACK);
        output.setText(R.string.empty_state);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(output, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(scroll, scrollParams);

        setContentView(root);

        if (savedInstanceState != null) {
            String saved = savedInstanceState.getString(STATE_REPORT);
            if (saved != null && !saved.isEmpty()) {
                report = saved;
                output.setText(report);
            }
        }

        readButton.setOnClickListener(v -> readClipboardAsync());
        copyButton.setOnClickListener(v -> confirmCopyReport());

        // targetSdk 35 means edge-to-edge is enforced on Android 15+.
        // Apply system bar insets so the UI is not drawn under the status bar.
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(pad + insets.getSystemWindowInsetLeft(),
                    pad + insets.getSystemWindowInsetTop(),
                    pad + insets.getSystemWindowInsetRight(),
                    pad + insets.getSystemWindowInsetBottom());
            return insets;
        });
        root.requestApplyInsets();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_REPORT, report);
    }

    private void readClipboardAsync() {
        readButton.setEnabled(false);
        copyButton.setEnabled(false);
        output.setText(R.string.reading);

        new Thread(() -> {
            String result;
            try {
                result = buildReport();
            } catch (Throwable t) {
                result = "FATAL ERROR while reading clipboard:\n" + t;
            }
            final String finalResult = result;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                report = finalResult;
                output.setText(report);
                readButton.setEnabled(true);
                copyButton.setEnabled(true);
            });
        }, "clipboard-inspector").start();
    }

    private String buildReport() {
        StringBuilder sb = new StringBuilder(4096);
        List<String> errors = new ArrayList<>();

        sb.append("=== ClipboardInspector v0.1 ===\n");
        sb.append("Generated: ").append(formatTimestamp(System.currentTimeMillis())).append("\n");
        sb.append("Privacy: this report may contain clipboard text and URI tokens. ")
                .append("Review it before sharing.\n");
        appendDeviceInfo(sb);
        sb.append("\n");

        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm == null) {
            sb.append("--- Clipboard metadata ---\n");
            sb.append("ClipboardManager: NULL (unexpected)\n");
            appendErrors(sb, errors);
            return sb.toString();
        }

        sb.append("--- Clipboard metadata ---\n");
        sb.append("ClipboardManager: ").append(cm.getClass().getName()).append("\n");

        boolean hasClip = false;
        try {
            hasClip = cm.hasPrimaryClip();
            sb.append("Has primary clip: ").append(hasClip).append("\n");
        } catch (Exception e) {
            errors.add("hasPrimaryClip: " + describe(e));
            sb.append("Has primary clip: ERROR\n");
        }

        ClipDescription description = null;
        try {
            description = cm.getPrimaryClipDescription();
            sb.append("Primary ClipDescription: ")
                    .append(description == null ? "NULL" : "present").append("\n");
        } catch (Exception e) {
            errors.add("getPrimaryClipDescription: " + describe(e));
            sb.append("Primary ClipDescription: ERROR\n");
        }

        ClipData clip = null;
        try {
            clip = cm.getPrimaryClip();
            sb.append("Primary ClipData: ")
                    .append(clip == null ? "NULL" : "present").append("\n");
        } catch (Exception e) {
            errors.add("getPrimaryClip: " + describe(e));
            sb.append("Primary ClipData: ERROR\n");
        }

        if (description == null && clip != null) {
            description = clip.getDescription();
            if (description != null) {
                sb.append("Note: getPrimaryClipDescription() was NULL; ")
                        .append("using ClipData.getDescription().\n");
            }
        }

        sb.append("\n--- ClipDescription ---\n");
        if (description == null) {
            sb.append("ClipDescription: NULL\n");
        } else {
            appendDescription(sb, description, errors);
        }

        sb.append("\n--- ClipData ---\n");
        if (clip == null) {
            sb.append("ClipData: NULL\n");
            if (!hasClip) {
                sb.append("The clipboard is empty.\n");
            } else {
                sb.append("The clipboard reports a primary clip, but ClipData is not readable.\n");
                sb.append("On Android 10+, the app must be in the foreground with window focus.\n");
            }
            appendErrors(sb, errors);
            return sb.toString();
        }

        sb.append("Item count: ").append(clip.getItemCount()).append("\n");

        for (int i = 0; i < clip.getItemCount(); i++) {
            ClipData.Item item = clip.getItemAt(i);
            sb.append("\n--- ClipData item [").append(i).append("] ---\n");
            if (item == null) {
                sb.append("Item: NULL\n");
                continue;
            }
            appendItem(sb, item, errors);
        }

        appendErrors(sb, errors);
        return sb.toString();
    }

    private void appendDeviceInfo(StringBuilder sb) {
        sb.append("Device: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
                .append(" (").append(Build.DEVICE).append("), brand=")
                .append(Build.BRAND).append("\n");
        sb.append("Android: ").append(Build.VERSION.RELEASE)
                .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("Build ID: ").append(Build.ID)
                .append(", incremental: ").append(Build.VERSION.INCREMENTAL).append("\n");
        sb.append("Fingerprint: ").append(Build.FINGERPRINT).append("\n");
    }

    private void appendDescription(StringBuilder sb, ClipDescription desc, List<String> errors) {
        CharSequence label = desc.getLabel();
        sb.append("Label: ")
                .append(label == null ? "NULL" : preview(label.toString(), MAX_VALUE_PREVIEW))
                .append("\n");

        int count = desc.getMimeTypeCount();
        sb.append("MIME type count: ").append(count).append("\n");
        for (int i = 0; i < count; i++) {
            sb.append("  [").append(i).append("] ").append(desc.getMimeType(i)).append("\n");
        }
        if (count == 0) {
            sb.append("  (none)\n");
        }

        sb.append("Has MIME image/*: ").append(desc.hasMimeType("image/*")).append("\n");
        sb.append("Has MIME text/*: ").append(desc.hasMimeType("text/*")).append("\n");

        try {
            String[] imageTypes = desc.filterMimeTypes("image/*");
            sb.append("filterMimeTypes(image/*): ")
                    .append(imageTypes == null ? "NULL" : join(imageTypes)).append("\n");
        } catch (Exception e) {
            errors.add("filterMimeTypes: " + describe(e));
            sb.append("filterMimeTypes(image/*): ERROR\n");
        }

        sb.append("Timestamp: ").append(desc.getTimestamp())
                .append(" (").append(formatTimestamp(desc.getTimestamp())).append(")\n");

        if (Build.VERSION.SDK_INT >= 31) {
            sb.append("Classification status: ")
                    .append(desc.getClassificationStatus()).append("\n");

            PersistableBundle extras = desc.getExtras();
            if (extras == null) {
                sb.append("Extras: NULL\n");
            } else {
                sb.append("Extras: ").append(extras.size()).append(" key(s)\n");
                Set<String> keys = extras.keySet();
                for (String key : keys) {
                    Object value;
                    try {
                        value = extras.get(key);
                    } catch (Exception e) {
                        value = "<error: " + e.getClass().getSimpleName() + ">";
                    }
                    sb.append("  ").append(key).append(" = ")
                            .append(preview(String.valueOf(value), MAX_VALUE_PREVIEW))
                            .append("\n");
                }
            }
        } else {
            sb.append("Extras: not available before API 31\n");
        }
    }

    private void appendItem(StringBuilder sb, ClipData.Item item, List<String> errors) {
        CharSequence text = item.getText();
        if (text == null) {
            sb.append("Text: NULL\n");
        } else {
            sb.append("Text length: ").append(text.length()).append("\n");
            sb.append("Text preview: ")
                    .append(preview(text.toString(), MAX_TEXT_PREVIEW)).append("\n");
        }

        try {
            String html = item.getHtmlText();
            if (html == null) {
                sb.append("HTML: NULL\n");
            } else {
                sb.append("HTML: present, length=").append(html.length()).append("\n");
            }
        } catch (Exception e) {
            errors.add("getHtmlText: " + describe(e));
            sb.append("HTML: ERROR\n");
        }

        Uri uri = item.getUri();
        if (uri == null) {
            sb.append("URI: NULL\n");
        } else {
            inspectUri(uri, sb, errors);
        }

        Intent intent = item.getIntent();
        if (intent == null) {
            sb.append("Intent: NULL\n");
        } else {
            appendIntent(sb, intent);
        }
    }

    private void appendIntent(StringBuilder sb, Intent intent) {
        sb.append("Intent action: ").append(nullable(intent.getAction())).append("\n");
        sb.append("Intent data: ").append(nullable(intent.getDataString())).append("\n");
        sb.append("Intent type: ").append(nullable(intent.getType())).append("\n");
        sb.append("Intent package: ").append(nullable(intent.getPackage())).append("\n");
        sb.append("Intent component: ")
                .append(intent.getComponent() == null
                        ? "NULL" : intent.getComponent().flattenToString())
                .append("\n");
        sb.append("Intent flags: ").append(formatFlags(intent.getFlags())).append("\n");
        sb.append("Intent flag names: ").append(describeFlags(intent.getFlags())).append("\n");

        Set<String> categories = intent.getCategories();
        if (categories == null || categories.isEmpty()) {
            sb.append("Intent categories: NULL\n");
        } else {
            sb.append("Intent categories: ").append(categories).append("\n");
        }

        Bundle extras = intent.getExtras();
        if (extras == null) {
            sb.append("Intent extras: NULL\n");
        } else {
            sb.append("Intent extras: ").append(extras.size()).append(" key(s)\n");
            for (String key : extras.keySet()) {
                sb.append("  ").append(key).append("\n");
            }
        }

        ClipData intentClip = intent.getClipData();
        if (intentClip != null) {
            sb.append("Intent ClipData item count: ")
                    .append(intentClip.getItemCount()).append("\n");
        }
    }

    private void inspectUri(Uri uri, StringBuilder sb, List<String> errors) {
        String uriString = uri.toString();
        sb.append("URI: ").append(preview(uriString, MAX_URI_LENGTH)).append("\n");
        if (uriString.length() > MAX_URI_LENGTH) {
            sb.append("URI total length: ").append(uriString.length()).append("\n");
        }
        sb.append("Scheme: ").append(nullable(uri.getScheme())).append("\n");
        sb.append("Authority: ").append(nullable(uri.getAuthority())).append("\n");
        sb.append("Path: ").append(nullable(uri.getPath())).append("\n");
        sb.append("Last path segment: ").append(nullable(uri.getLastPathSegment())).append("\n");
        sb.append("Query: ").append(nullable(uri.getQuery())).append("\n");

        ContentResolver resolver = getContentResolver();

        sb.append("\n--- URI permission ---\n");
        appendUriPermission(sb, uri, errors);

        sb.append("\n--- ContentResolver access ---\n");
        try {
            sb.append("getType(): ").append(nullable(resolver.getType(uri))).append("\n");
        } catch (Exception e) {
            errors.add("getType(" + uri + "): " + describe(e));
            sb.append("getType(): ERROR: ").append(describe(e)).append("\n");
        }

        try {
            String[] streamTypes = resolver.getStreamTypes(uri, "*/*");
            sb.append("getStreamTypes(*/*): ")
                    .append(streamTypes == null ? "NULL" : join(streamTypes)).append("\n");
        } catch (Exception e) {
            errors.add("getStreamTypes(" + uri + "): " + describe(e));
            sb.append("getStreamTypes(*/*): ERROR: ").append(describe(e)).append("\n");
        }

        sb.append("openAssetFileDescriptor(\"r\"): ");
        try (AssetFileDescriptor afd = resolver.openAssetFileDescriptor(uri, "r")) {
            if (afd == null) {
                sb.append("NULL descriptor\n");
            } else {
                sb.append("SUCCESS\n");
                sb.append("  declaredLength: ").append(afd.getDeclaredLength()).append("\n");
                sb.append("  startOffset: ").append(afd.getStartOffset()).append("\n");
                sb.append("  length: ").append(afd.getLength()).append("\n");
                sb.append("  fileDescriptor valid: ")
                        .append(afd.getFileDescriptor() != null
                                && afd.getFileDescriptor().valid())
                        .append("\n");
            }
        } catch (Exception e) {
            errors.add("openAssetFileDescriptor(" + uri + "): " + describe(e));
            sb.append("FAILED: ").append(describe(e)).append("\n");
        }

        sb.append("openInputStream test: ");
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) {
                sb.append("NULL stream\n");
            } else {
                byte[] buffer = new byte[32];
                int read = in.read(buffer);
                sb.append("SUCCESS, first read = ").append(read).append(" byte(s)\n");
                if (read > 0) {
                    sb.append("  first bytes: ").append(toHex(buffer, read)).append("\n");
                    sb.append("  detected magic: ").append(detectMagic(buffer, read)).append("\n");
                }
            }
        } catch (Exception e) {
            errors.add("openInputStream(" + uri + "): " + describe(e));
            sb.append("FAILED: ").append(describe(e)).append("\n");
        }
    }

    private void appendUriPermission(StringBuilder sb, Uri uri, List<String> errors) {
        int pid = Process.myPid();
        int uid = Process.myUid();
        try {
            int read = checkUriPermission(
                    uri, pid, uid, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            int write = checkUriPermission(
                    uri, pid, uid, Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            sb.append("checkUriPermission READ: ").append(permissionToString(read)).append("\n");
            sb.append("checkUriPermission WRITE: ").append(permissionToString(write)).append("\n");
        } catch (Exception e) {
            errors.add("checkUriPermission(" + uri + "): " + describe(e));
            sb.append("checkUriPermission: ERROR: ").append(describe(e)).append("\n");
        }

        try {
            List<UriPermission> persisted = getContentResolver().getPersistedUriPermissions();
            int matches = 0;
            for (UriPermission permission : persisted) {
                if (permission.getUri().equals(uri)) {
                    matches++;
                    sb.append("Persisted grant: read=")
                            .append(permission.isReadPermission())
                            .append(", write=").append(permission.isWritePermission())
                            .append("\n");
                }
            }
            sb.append("Persisted grants for this URI: ").append(matches)
                    .append(" (total persisted grants: ").append(persisted.size())
                    .append(")\n");
        } catch (Exception e) {
            errors.add("getPersistedUriPermissions: " + describe(e));
            sb.append("Persisted grants: ERROR: ").append(describe(e)).append("\n");
        }
    }

    private void confirmCopyReport() {
        if (report.isEmpty()) {
            Toast.makeText(this, R.string.nothing_to_copy, Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.copy_dialog_title)
                .setMessage(R.string.copy_dialog_message)
                .setPositiveButton(R.string.copy_confirm, (dialog, which) -> copyReport())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void copyReport() {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm == null) {
            Toast.makeText(this, R.string.clipboard_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            cm.setPrimaryClip(ClipData.newPlainText(getString(R.string.report_label), report));
            Toast.makeText(this, R.string.report_copied, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this,
                    "Could not copy report: " + e.getClass().getSimpleName(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void appendErrors(StringBuilder sb, List<String> errors) {
        sb.append("\n--- Exceptions ---\n");
        if (errors.isEmpty()) {
            sb.append("None\n");
            return;
        }
        for (int i = 0; i < errors.size(); i++) {
            sb.append("[").append(i + 1).append("] ").append(errors.get(i)).append("\n");
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private static String describe(Exception e) {
        String message = e.getMessage();
        String text = e.getClass().getSimpleName()
                + (message == null || message.isEmpty() ? "" : ": " + message);
        Throwable cause = e.getCause();
        if (cause != null) {
            text += " (cause: " + cause.getClass().getSimpleName()
                    + (cause.getMessage() == null ? "" : ": " + cause.getMessage()) + ")";
        }
        return text;
    }

    private static String permissionToString(int permission) {
        return permission == PackageManager.PERMISSION_GRANTED ? "GRANTED" : "DENIED";
    }

    private static String nullable(String value) {
        return value == null ? "NULL" : value;
    }

    private static String preview(String value, int max) {
        if (value == null) {
            return "NULL";
        }
        String escaped = value
                .replace("\r", "\\r")
                .replace("\n", "\\n")
                .replace("\t", "\\t");
        if (escaped.length() <= max) {
            return escaped;
        }
        return escaped.substring(0, max)
                + "... (truncated, total " + value.length() + " chars)";
    }

    private static String formatTimestamp(long millis) {
        if (millis <= 0) {
            return "N/A";
        }
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US)
                .format(new Date(millis));
    }

    private static String formatFlags(int flags) {
        return String.format(Locale.US, "0x%08X (%d)", flags, flags);
    }

    private static String describeFlags(int flags) {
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

    private static String join(String[] values) {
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

    private static String joinList(List<String> values) {
        if (values.isEmpty()) {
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

    private static String toHex(byte[] data, int length) {
        StringBuilder b = new StringBuilder(length * 3);
        for (int i = 0; i < length; i++) {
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

    private static String detectMagic(byte[] data, int length) {
        if (length >= 8
                && (data[0] & 0xFF) == 0x89
                && data[1] == 'P' && data[2] == 'N' && data[3] == 'G'
                && data[4] == 0x0D && data[5] == 0x0A
                && data[6] == 0x1A && data[7] == 0x0A) {
            return "PNG";
        }
        if (length >= 3
                && (data[0] & 0xFF) == 0xFF
                && (data[1] & 0xFF) == 0xD8
                && (data[2] & 0xFF) == 0xFF) {
            return "JPEG";
        }
        if (length >= 6
                && data[0] == 'G' && data[1] == 'I' && data[2] == 'F'
                && data[3] == '8' && (data[4] == '7' || data[4] == '9')
                && data[5] == 'a') {
            return "GIF";
        }
        if (length >= 12
                && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
            return "WEBP";
        }
        if (length >= 4
                && data[0] == '%' && data[1] == 'P' && data[2] == 'D' && data[3] == 'F') {
            return "PDF";
        }
        if (length >= 2 && data[0] == 'B' && data[1] == 'M') {
            return "BMP";
        }
        return "unknown";
    }
}
