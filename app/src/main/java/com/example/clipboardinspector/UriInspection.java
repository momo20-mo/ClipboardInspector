package com.example.clipboardinspector;

import android.content.ContentResolver;
import android.content.Context;
import android.content.UriPermission;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Process;
import android.provider.OpenableColumns;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** All results of inspecting one ClipData.Item URI. */
final class UriInspection {

    final Uri uri;
    final List<String> statuses = new ArrayList<>();
    final List<String> notes = new ArrayList<>();

    String scheme;
    String authority;
    String path;
    String lastSegment;
    String query;
    String displayName;
    Long cursorSize;
    String providerMime;
    String[] streamTypes;

    boolean afdOpened;
    long afdDeclaredLength;
    long afdLength;
    long afdStartOffset;
    String afdError;

    boolean uriOpenSuccess;
    int headerLength;
    byte[] header = new byte[Util.HEADER_BYTES];
    String uriOpenError;

    String magic = "UNKNOWN";
    String headerHex = "(none)";

    int boundsWidth = -1;
    int boundsHeight = -1;
    String outMimeType;
    String boundsError;

    boolean decodeSuccess;
    int decodedWidth = -1;
    int decodedHeight = -1;
    int sampleSize = 1;
    String decodeError;
    Bitmap bitmap;

    String readPermission = "UNKNOWN";
    String writePermission = "UNKNOWN";
    int persistedMatches;
    int persistedTotal;
    String permissionError;

    private UriInspection(Uri uri) {
        this.uri = uri;
    }

    static UriInspection inspect(Context context, Uri uri, String clipMime, List<String> errors) {
        UriInspection r = new UriInspection(uri);
        ContentResolver resolver = context.getContentResolver();

        r.scheme = uri.getScheme();
        r.authority = uri.getAuthority();
        r.path = uri.getPath();
        r.lastSegment = uri.getLastPathSegment();
        r.query = uri.getQuery();

        inspectPermissions(context, uri, r, errors);

        try {
            r.providerMime = resolver.getType(uri);
        } catch (Throwable t) {
            String message = "getType: " + Util.describe(t);
            r.notes.add(message);
            addError(errors, message);
        }
        try {
            r.streamTypes = resolver.getStreamTypes(uri, "*/*");
        } catch (Throwable t) {
            String message = "getStreamTypes: " + Util.describe(t);
            r.notes.add(message);
            addError(errors, message);
        }

        String[] projection = {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        try (Cursor cursor = resolver.query(uri, projection, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (nameIndex >= 0) {
                    r.displayName = cursor.getString(nameIndex);
                }
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    r.cursorSize = cursor.getLong(sizeIndex);
                }
            }
        } catch (Throwable t) {
            String message = "query(DISPLAY_NAME/SIZE): " + Util.describe(t);
            r.notes.add(message);
            addError(errors, message);
        }

        try (android.content.res.AssetFileDescriptor afd =
                     resolver.openAssetFileDescriptor(uri, "r")) {
            if (afd == null) {
                r.afdError = "NULL descriptor";
            } else {
                r.afdOpened = true;
                r.afdDeclaredLength = afd.getDeclaredLength();
                r.afdLength = afd.getLength();
                r.afdStartOffset = afd.getStartOffset();
            }
        } catch (Throwable t) {
            r.afdError = Util.describe(t);
            addError(errors, "openAssetFileDescriptor: " + r.afdError);
        }

        // A fresh stream for the header read.
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) {
                r.uriOpenError = "NULL stream";
            } else {
                r.uriOpenSuccess = true;
                readHeader(in, r);
                r.headerHex = Util.toHex(r.header, r.headerLength);
                r.magic = Util.detectMagic(r.header, r.headerLength);
            }
        } catch (Throwable t) {
            r.uriOpenError = Util.describe(t);
            addError(errors, "openInputStream(header): " + r.uriOpenError);
        }

        // Bounds pass: another fresh stream, never holds the bitmap.
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) {
                r.boundsError = "NULL stream";
            } else {
                BitmapFactory.decodeStream(in, null, bounds);
                r.boundsWidth = bounds.outWidth;
                r.boundsHeight = bounds.outHeight;
                r.outMimeType = bounds.outMimeType;
            }
        } catch (Throwable t) {
            r.boundsError = Util.describe(t);
            addError(errors, "BitmapFactory bounds pass: " + r.boundsError);
        }

        // Decoded pass: capped sample size, RGB_565 to limit memory.
        if (r.boundsWidth > 0 && r.boundsHeight > 0) {
            r.sampleSize = Util.sampleSize(r.boundsWidth, r.boundsHeight,
                    Util.MAX_PREVIEW_DIMENSION, Util.MAX_PREVIEW_PIXELS);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = r.sampleSize;
            options.inPreferredConfig = Bitmap.Config.RGB_565;
            try (InputStream in = resolver.openInputStream(uri)) {
                if (in == null) {
                    r.decodeError = "NULL stream";
                } else {
                    r.bitmap = BitmapFactory.decodeStream(in, null, options);
                    if (r.bitmap != null) {
                        r.decodeSuccess = true;
                        r.decodedWidth = r.bitmap.getWidth();
                        r.decodedHeight = r.bitmap.getHeight();
                    } else {
                        r.decodeError = "BitmapFactory.decodeStream returned NULL";
                    }
                }
            } catch (OutOfMemoryError oom) {
                r.decodeError = "OutOfMemoryError (preview skipped)";
                addError(errors, "Bitmap decode OOM: " + oom.getClass().getName());
            } catch (Throwable t) {
                r.decodeError = Util.describe(t);
                addError(errors, "BitmapFactory decode pass: " + r.decodeError);
            }
        }

        buildStatuses(r, clipMime);
        return r;
    }

    private static void inspectPermissions(Context context, Uri uri, UriInspection r,
                                           List<String> errors) {
        int pid = Process.myPid();
        int uid = Process.myUid();
        try {
            r.readPermission = Util.permissionToString(context.checkUriPermission(
                    uri, pid, uid, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION));
            r.writePermission = Util.permissionToString(context.checkUriPermission(
                    uri, pid, uid, android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION));
        } catch (Throwable t) {
            r.permissionError = Util.describe(t);
            addError(errors, "checkUriPermission: " + r.permissionError);
        }
        try {
            List<UriPermission> persisted = context.getContentResolver()
                    .getPersistedUriPermissions();
            r.persistedTotal = persisted == null ? 0 : persisted.size();
            if (persisted != null) {
                for (UriPermission permission : persisted) {
                    if (permission != null && uri.equals(permission.getUri())) {
                        r.persistedMatches++;
                    }
                }
            }
        } catch (Throwable t) {
            String message = "getPersistedUriPermissions: " + Util.describe(t);
            r.notes.add(message);
            addError(errors, message);
        }
    }

    private static void buildStatuses(UriInspection r, String clipMime) {
        r.statuses.add(r.uriOpenSuccess ? "URI_OPEN_SUCCESS" : "URI_OPEN_FAILED");
        r.statuses.add("GRANTED".equals(r.readPermission)
                ? "URI_PERMISSION_GRANTED" : "URI_PERMISSION_DENIED");
        r.statuses.add(r.decodeSuccess ? "IMAGE_DECODE_SUCCESS" : "IMAGE_DECODE_FAILED");

        boolean magicImage = Util.isImageMagic(r.magic);
        if ("PDF".equals(r.magic) || "ZIP".equals(r.magic)) {
            r.statuses.add("NOT_AN_IMAGE");
        } else if ("UNKNOWN".equals(r.magic)) {
            r.statuses.add("UNKNOWN_FILE_FORMAT");
        }

        boolean genericProvider = Util.isGenericMime(r.providerMime);
        if (genericProvider && magicImage && r.decodeSuccess) {
            r.statuses.add("PROVIDER_GENERIC_MIME");
            r.notes.add("Provider MIME 不准确，但文件实际是有效 " + r.magic + " 图片。");
        } else if (Util.isGenericMime(clipMime) && genericProvider) {
            r.statuses.add("MIME_UNDECLARED");
        } else if (consistent(clipMime, r.providerMime, r.outMimeType, r.magic)) {
            r.statuses.add("MIME_MATCH");
        } else {
            r.statuses.add("MIME_MISMATCH");
        }

        if (!"GRANTED".equals(r.readPermission) && r.uriOpenSuccess) {
            r.notes.add("checkUriPermission 为 DENIED，但 openInputStream 成功；"
                    + "以实际读取结果为准。");
        }
        if ("GRANTED".equals(r.readPermission) && !r.uriOpenSuccess) {
            r.notes.add("checkUriPermission 为 GRANTED，但 openInputStream 失败；"
                    + "以实际读取结果为准。");
        }
    }

    private static boolean consistent(String clipMime, String providerMime,
                                      String outMimeType, String magic) {
        String clipFamily = Util.mimeFamily(clipMime);
        String providerFamily = Util.mimeFamily(providerMime);
        String decodeFamily = Util.mimeFamily(outMimeType);
        int declared = 0;
        int matching = 0;
        if (clipFamily != null) {
            declared++;
            if (clipFamily.equals(magic)) {
                matching++;
            }
        }
        if (providerFamily != null) {
            declared++;
            if (providerFamily.equals(magic)) {
                matching++;
            }
        }
        if (decodeFamily != null) {
            declared++;
            if (decodeFamily.equals(magic)) {
                matching++;
            }
        }
        return declared > 0 && matching == declared && "UNKNOWN".equals(magic) == false;
    }

    private static void readHeader(InputStream in, UriInspection r) throws java.io.IOException {
        byte[] header = r.header;
        while (r.headerLength < header.length) {
            int read = in.read(header, r.headerLength, header.length - r.headerLength);
            if (read < 0 || read == 0) {
                break;
            }
            r.headerLength += read;
        }
    }

    private static void addError(List<String> errors, String message) {
        if (errors != null && message != null) {
            errors.add(message);
        }
    }

    String toReport() {
        StringBuilder b = new StringBuilder();
        b.append("URI: ").append(uri == null ? "NULL" : Util.preview(uri.toString(), 1000)).append('\n');
        if (uri != null && uri.toString().length() > 1000) {
            b.append("URI total length: ").append(uri.toString().length()).append('\n');
        }
        b.append("Scheme: ").append(Util.nullable(scheme)).append('\n');
        b.append("Authority: ").append(Util.nullable(authority)).append('\n');
        b.append("Path: ").append(Util.nullable(path)).append('\n');
        b.append("Last path segment: ").append(Util.nullable(lastSegment)).append('\n');
        b.append("Query: ").append(Util.nullable(query)).append('\n');
        b.append("Display name: ").append(Util.nullable(displayName)).append('\n');
        b.append("Cursor SIZE: ").append(cursorSize == null ? "NULL" : cursorSize).append('\n');

        b.append("\n--- URI permission ---\n");
        b.append("checkUriPermission READ: ").append(readPermission).append('\n');
        b.append("checkUriPermission WRITE: ").append(writePermission).append('\n');
        b.append("Persisted grants for this URI: ").append(persistedMatches)
                .append(" (total: ").append(persistedTotal).append(")\n");
        if (permissionError != null) {
            b.append("Permission error: ").append(permissionError).append('\n');
        }

        b.append("\n--- ContentResolver access ---\n");
        b.append("getType(): ").append(Util.nullable(providerMime)).append('\n');
        b.append("getStreamTypes(*/*): ").append(Util.join(streamTypes)).append('\n');
        b.append("openAssetFileDescriptor(\"r\"): ")
                .append(afdOpened ? "SUCCESS" : "FAILED").append('\n');
        if (afdOpened) {
            b.append("  declaredLength: ").append(afdDeclaredLength).append('\n');
            b.append("  getLength(): ").append(afdLength).append('\n');
            b.append("  startOffset: ").append(afdStartOffset).append('\n');
            if (afdDeclaredLength == -1) {
                b.append("  NOTE: declaredLength = -1 (UNKNOWN_LENGTH); ")
                        .append("getLength() above is a separate value and is not used as the declared length.\n");
            }
        } else {
            b.append("  error: ").append(Util.nullable(afdError)).append('\n');
        }
        b.append("openInputStream: ").append(uriOpenSuccess ? "SUCCESS" : "FAILED").append('\n');
        if (!uriOpenSuccess) {
            b.append("  error: ").append(Util.nullable(uriOpenError)).append('\n');
        }

        b.append("\n--- File signature ---\n");
        b.append("Header bytes read: ").append(headerLength).append('\n');
        b.append("First ").append(Util.HEADER_BYTES).append(" bytes HEX: ")
                .append(headerHex).append('\n');
        b.append("Actual format (magic): ").append(magic).append('\n');
        b.append("ClipDescription MIME: (see item header)\n");
        b.append("Provider MIME: ").append(Util.nullable(providerMime)).append('\n');
        b.append("BitmapFactory.outMimeType: ").append(Util.nullable(outMimeType)).append('\n');

        b.append("\n--- Image decode ---\n");
        b.append("Bounds width x height: ").append(boundsWidth).append(" x ")
                .append(boundsHeight).append('\n');
        if (boundsError != null) {
            b.append("Bounds error: ").append(boundsError).append('\n');
        }
        b.append("inSampleSize: ").append(sampleSize).append('\n');
        b.append("Decode: ").append(decodeSuccess ? "SUCCESS" : "FAILED").append('\n');
        if (decodeSuccess) {
            b.append("Preview size: ").append(decodedWidth).append(" x ")
                    .append(decodedHeight).append('\n');
        } else {
            b.append("Decode error: ").append(Util.nullable(decodeError)).append('\n');
        }

        b.append("\n--- Diagnostics statuses ---\n");
        b.append(Util.joinList(statuses)).append('\n');
        b.append("Notes: ").append(Util.joinList(notes)).append('\n');
        return b.toString();
    }

    /** Kept so the helper import is explicit and reusable in other sections. */
    static byte[] firstBytes(byte[] source, int length) {
        return source == null ? new byte[0] : Arrays.copyOf(source,
                Math.min(source.length, length));
    }
}
