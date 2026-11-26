package com.example.clipboardinspector;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Native Java Activity. No clipboard listener, no INTERNET permission, no
 * background upload, and no clipboard data written to logcat.
 */
public class MainActivity extends Activity {

    private static final int REQ_EXPORT_REPORT = 101;
    private static final int REQ_EXPORT_IMAGE = 102;
    private static final String[] SECTIONS = {
            "Overview", "Content", "HTML Inspector", "Image Inspector",
            "URI Inspector", "Diagnostics", "Raw Report"
    };

    /** Survives rotation without re-reading the clipboard. */
    private static ClipboardSnapshot lastSnapshot;

    private ClipboardSnapshot snapshot;
    private String currentSection = SECTIONS[0];
    private Uri pendingImageUri;
    private String pendingImageName;

    private TextView statusText;
    private FrameLayout sectionContainer;
    private Button readButton;
    private Button exportReportButton;
    private Button exportImageButton;
    private Button refreshButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        final int pad = dp(16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText(R.string.app_title);
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.BLACK);
        root.addView(title, matchWrap());

        TextView privacy = new TextView(this);
        privacy.setText(R.string.privacy_warning);
        privacy.setTextSize(11);
        privacy.setTextColor(Color.rgb(176, 0, 32));
        privacy.setPadding(0, dp(4), 0, dp(8));
        root.addView(privacy, matchWrap());

        statusText = new TextView(this);
        statusText.setTextSize(12);
        statusText.setTextColor(Color.DKGRAY);
        statusText.setText(R.string.empty_state);
        root.addView(statusText, matchWrap());

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        readButton = button(R.string.read_clipboard);
        exportReportButton = button(R.string.export_report);
        exportImageButton = button(R.string.export_original_image);
        refreshButton = button(R.string.refresh);
        actions.addView(readButton, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        for (Button b : new Button[]{exportReportButton, exportImageButton, refreshButton}) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            p.leftMargin = dp(4);
            actions.addView(b, p);
        }
        HorizontalScrollView actionScroll = new HorizontalScrollView(this);
        actionScroll.setHorizontalScrollBarEnabled(true);
        actionScroll.addView(actions, new HorizontalScrollView.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(actionScroll, matchWrap());

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        for (String section : SECTIONS) {
            Button tab = new Button(this);
            tab.setText(section);
            tab.setTextSize(11);
            final String selected = section;
            tab.setOnClickListener(v -> {
                currentSection = selected;
                renderSection();
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            p.leftMargin = dp(2);
            tabs.addView(tab, p);
        }
        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.addView(tabs, new HorizontalScrollView.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams tabParams = matchWrap();
        tabParams.topMargin = dp(6);
        tabParams.bottomMargin = dp(6);
        root.addView(tabScroll, tabParams);

        sectionContainer = new FrameLayout(this);
        sectionContainer.setBackgroundColor(Color.WHITE);
        root.addView(sectionContainer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);

        readButton.setOnClickListener(v -> readClipboardAsync());
        exportReportButton.setOnClickListener(v -> exportReport());
        exportImageButton.setOnClickListener(v -> chooseImageForExport());
        refreshButton.setOnClickListener(v -> refreshView());

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            root.setPadding(pad + insets.getSystemWindowInsetLeft(),
                    pad + insets.getSystemWindowInsetTop(),
                    pad + insets.getSystemWindowInsetRight(),
                    pad + insets.getSystemWindowInsetBottom());
            return insets;
        });
        root.requestApplyInsets();

        if (savedInstanceState != null) {
            String saved = savedInstanceState.getString("report");
            if (!TextUtils.isEmpty(saved)) {
                statusText.setText(R.string.restored_report);
                showPlainText(saved, true);
            }
        }
        if (snapshot == null && lastSnapshot != null) {
            snapshot = lastSnapshot;
            statusText.setText(snapshot == null ? R.string.empty_state : R.string.restored_snapshot);
        }
        if (snapshot != null) {
            renderSection();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString("report", snapshot == null ? "" : snapshot.toReport());
        if (pendingImageUri != null) {
            outState.putString("pendingImageUri", pendingImageUri.toString());
        }
        if (pendingImageName != null) {
            outState.putString("pendingImageName", pendingImageName);
        }
    }

    @Override
    protected void onRestoreInstanceState(Bundle state) {
        super.onRestoreInstanceState(state);
        if (state == null) {
            return;
        }
        String uri = state.getString("pendingImageUri");
        if (uri != null) {
            pendingImageUri = Uri.parse(uri);
        }
        pendingImageName = state.getString("pendingImageName");
    }

    private Button button(int textRes) {
        Button b = new Button(this);
        b.setText(textRes);
        b.setTextSize(12);
        return b;
    }

    private void setBusy(boolean busy) {
        readButton.setEnabled(!busy);
        exportReportButton.setEnabled(!busy && snapshot != null);
        exportImageButton.setEnabled(!busy && snapshot != null);
        refreshButton.setEnabled(!busy && snapshot != null);
    }

    private void readClipboardAsync() {
        setBusy(true);
        statusText.setText(R.string.reading);
        final Context app = getApplicationContext();
        new Thread(() -> {
            ClipboardSnapshot fresh = null;
            String fatal = null;
            try {
                fresh = ClipboardSnapshot.capture(app);
                fresh.inspect(app);
            } catch (Throwable t) {
                fatal = Util.describe(t);
            }
            final ClipboardSnapshot result = fresh;
            final String fatalResult = fatal;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                setBusy(false);
                if (result == null) {
                    statusText.setText("Fatal error: " + fatalResult);
                    showPlainText("Fatal error while reading clipboard:\n" + fatalResult, false);
                    return;
                }
                snapshot = result;
                lastSnapshot = result;
                statusText.setText("Snapshot: " + Util.formatTimestamp(result.capturedAt)
                        + " | items: " + result.items.size());
                renderSection();
                Toast.makeText(this, R.string.snapshot_ready, Toast.LENGTH_SHORT).show();
            });
        }, "clipboard-snapshot").start();
    }

    private void refreshView() {
        if (snapshot == null) {
            Toast.makeText(this, R.string.nothing_to_show, Toast.LENGTH_SHORT).show();
            return;
        }
        renderSection();
        Toast.makeText(this, R.string.view_refreshed, Toast.LENGTH_SHORT).show();
    }

    private void renderSection() {
        if (snapshot == null) {
            showPlainText(getString(R.string.empty_state), false);
            return;
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(4), 0, dp(12));

        switch (currentSection) {
            case "Content":
                addText(content, snapshot.toContentText(), false);
                for (ItemSnapshot item : snapshot.items) {
                    addItemImages(content, item);
                }
                break;
            case "HTML Inspector":
                addText(content, snapshot.toHtmlText(), false);
                addHtmlPreviews(content);
                break;
            case "Image Inspector":
                addText(content, snapshot.toImageText(), false);
                for (ItemSnapshot item : snapshot.items) {
                    if (item.uriInspection != null && item.uriInspection.bitmap != null) {
                        addImage(content, "Item[" + item.index + "] decoded preview",
                                item.uriInspection.bitmap);
                    }
                }
                break;
            case "URI Inspector":
                addText(content, snapshot.toUriText(), false);
                break;
            case "Diagnostics":
                addText(content, snapshot.toDiagnosticsText(), false);
                break;
            case "Raw Report":
                addText(content, snapshot.toReport(), true);
                break;
            case "Overview":
            default:
                addText(content, snapshot.toOverviewText(), false);
                break;
        }

        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        sectionContainer.removeAllViews();
        sectionContainer.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void showPlainText(String text, boolean monospace) {
        ScrollView scroll = new ScrollView(this);
        TextView view = new TextView(this);
        view.setText(text == null ? "" : text);
        view.setTextIsSelectable(true);
        view.setTextSize(12);
        view.setTextColor(Color.BLACK);
        if (monospace) {
            view.setTypeface(Typeface.MONOSPACE);
        }
        scroll.addView(view, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        sectionContainer.removeAllViews();
        sectionContainer.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void addText(LinearLayout parent, String text, boolean monospace) {
        TextView view = new TextView(this);
        view.setText(text == null ? "" : text);
        view.setTextIsSelectable(true);
        view.setTextSize(12);
        view.setTextColor(Color.BLACK);
        if (monospace) {
            view.setTypeface(Typeface.MONOSPACE);
        }
        parent.addView(view, matchWrap());
    }

    private void addItemImages(LinearLayout parent, ItemSnapshot item) {
        if (item.uriInspection != null && item.uriInspection.bitmap != null) {
            addImage(parent, "Item[" + item.index + "] image preview",
                    item.uriInspection.bitmap);
        }
        if (item.htmlAnalysis != null) {
            for (int i = 0; i < item.htmlAnalysis.base64Images.size()
                    && i < HtmlAnalysis.MAX_BASE64_PREVIEWS; i++) {
                HtmlAnalysis.HtmlImageInfo info = item.htmlAnalysis.base64Images.get(i);
                if (info.preview != null) {
                    addImage(parent, "Item[" + item.index + "] data:image preview "
                            + (i + 1) + " (" + info.mime + ")", info.preview);
                }
            }
        }
    }

    private void addHtmlPreviews(LinearLayout parent) {
        for (ItemSnapshot item : snapshot.items) {
            if (item.htmlNull || item.htmlAnalysis == null) {
                continue;
            }
            TextView label = new TextView(this);
            label.setText("Item[" + item.index + "] safe HTML preview (text subset):");
            label.setTextColor(Color.rgb(20, 60, 140));
            label.setTypeface(Typeface.DEFAULT_BOLD);
            label.setTextSize(12);
            parent.addView(label, matchWrap());

            TextView preview = new TextView(this);
            preview.setText(item.htmlAnalysis.safePreview);
            preview.setTextIsSelectable(true);
            preview.setTextSize(12);
            preview.setTextColor(Color.BLACK);
            parent.addView(preview, matchWrap());

            addItemImages(parent, item);
        }
    }

    private void addImage(LinearLayout parent, String label, Bitmap bitmap) {
        TextView caption = new TextView(this);
        caption.setText(label);
        caption.setTextSize(11);
        caption.setTextColor(Color.DKGRAY);
        parent.addView(caption, matchWrap());

        ImageView image = new ImageView(this);
        image.setImageBitmap(bitmap);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setAdjustViewBounds(true);
        LinearLayout.LayoutParams params = matchWrap();
        params.height = dp(300);
        parent.addView(image, params);
    }

    private void exportReport() {
        if (snapshot == null) {
            Toast.makeText(this, R.string.nothing_to_show, Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TITLE, "ClipboardInspector_Report.txt");
        startActivityForResult(intent, REQ_EXPORT_REPORT);
    }

    private void chooseImageForExport() {
        if (snapshot == null) {
            Toast.makeText(this, R.string.nothing_to_show, Toast.LENGTH_SHORT).show();
            return;
        }
        final List<Uri> uris = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        for (ItemSnapshot item : snapshot.items) {
            if (!item.uriNull && item.uri != null) {
                uris.add(item.uri);
                labels.add("Item[" + item.index + "] "
                        + Util.preview(Util.nullable(item.uri.getLastPathSegment()), 80));
            }
        }
        if (uris.isEmpty()) {
            Toast.makeText(this, R.string.no_image_to_export, Toast.LENGTH_SHORT).show();
            return;
        }
        if (uris.size() == 1) {
            startImageExport(uris.get(0), suggestedImageName(uris.get(0), 0));
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.pick_image_title)
                .setItems(labels.toArray(new String[0]), (dialog, which) ->
                        startImageExport(uris.get(which), suggestedImageName(uris.get(which), which)))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private String suggestedImageName(Uri uri, int index) {
        String name = null;
        if (uri != null) {
            name = uri.getLastPathSegment();
            if (name != null) {
                int query = name.indexOf('?');
                if (query >= 0) {
                    name = name.substring(0, query);
                }
            }
        }
        if (name == null || name.trim().isEmpty()) {
            name = "clipboard_original_" + index;
        }
        return Util.safeFileName(name, "clipboard_original_" + index);
    }

    private void startImageExport(Uri source, String name) {
        pendingImageUri = source;
        pendingImageName = name;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        String mime = null;
        if (snapshot != null) {
            for (ItemSnapshot item : snapshot.items) {
                if (!item.uriNull && item.uri != null && item.uri.equals(source)
                        && item.uriInspection != null) {
                    mime = item.uriInspection.providerMime;
                    break;
                }
            }
        }
        intent.setType(mime == null || mime.trim().isEmpty() ? "*/*" : mime);
        intent.putExtra(Intent.EXTRA_TITLE, name);
        startActivityForResult(intent, REQ_EXPORT_IMAGE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri target = data.getData();
        if (requestCode == REQ_EXPORT_REPORT) {
            if (snapshot == null) {
                return;
            }
            byte[] bytes = snapshot.toReport().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = getContentResolver().openOutputStream(target, "w")) {
                if (out == null) {
                    Toast.makeText(this, R.string.export_failed, Toast.LENGTH_LONG).show();
                    return;
                }
                out.write(bytes);
                out.flush();
                Toast.makeText(this, R.string.report_saved, Toast.LENGTH_SHORT).show();
            } catch (Throwable t) {
                Toast.makeText(this, "Export failed: " + Util.preview(Util.describe(t), 200),
                        Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_EXPORT_IMAGE) {
            if (pendingImageUri == null) {
                Toast.makeText(this, R.string.export_failed, Toast.LENGTH_LONG).show();
                return;
            }
            try (InputStream in = getContentResolver().openInputStream(pendingImageUri);
                 OutputStream out = getContentResolver().openOutputStream(target, "w")) {
                if (in == null || out == null) {
                    Toast.makeText(this, R.string.export_failed, Toast.LENGTH_LONG).show();
                    return;
                }
                byte[] buffer = new byte[Util.COPY_BUFFER];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                out.flush();
                Toast.makeText(this, R.string.image_saved, Toast.LENGTH_SHORT).show();
            } catch (Throwable t) {
                Toast.makeText(this, "Export failed: " + Util.preview(Util.describe(t), 200),
                        Toast.LENGTH_LONG).show();
            }
            pendingImageUri = null;
            pendingImageName = null;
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
}
