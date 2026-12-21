package dev.peanuts.overlay;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Storage Access Framework (SAF) tree implementation of {@link TuningStore} using
 * {@link DocumentsContract} + {@link ContentResolver} (zero extra manifest permissions
 * or external dependencies).
 *
 * All I/O catches SecurityException/IOException and returns null/false so
 * {@link TuningStore.Fallback} transparently degrades to local storage if permissions
 * are revoked or the folder is deleted.
 */
public final class SafTuningStore implements TuningStore {
    /** Activity request code for ACTION_OPEN_DOCUMENT_TREE ("TS"). */
    public static final int REQUEST_PICK_FOLDER = 0x5453;

    private static final String PREF_URI = "pn_tuning_saf_uri";
    private static final String PREF_LABEL = "pn_tuning_saf_label";
    private static final String PUBLIC_LOCAL_DIR = "/sdcard/Documents/PeanutsNative/tuning";

    private final Context ctx;
    private final Uri treeUri;
    private final String displayLabel;

    public SafTuningStore(Context ctx, Uri treeUri, String displayLabel) {
        this.ctx = ctx.getApplicationContext();
        this.treeUri = treeUri;
        this.displayLabel = (displayLabel != null && !displayLabel.isEmpty()) ? displayLabel : "Shared folder";
    }

    @SuppressWarnings("deprecation")
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(Hud.PREFS, Context.MODE_MULTI_PROCESS);
    }

    public static Uri savedTreeUri(Context c) {
        String s = prefs(c).getString(PREF_URI, null);
        if (s == null || s.isEmpty()) return null;
        try { return Uri.parse(s); } catch (RuntimeException e) { return null; }
    }

    public static String savedLabel(Context c) {
        Uri u = savedTreeUri(c);
        if (u == null) return "Local (default)";
        String lbl = prefs(c).getString(PREF_LABEL, null);
        return (lbl != null && !lbl.isEmpty()) ? lbl : fallbackNameFromUri(u);
    }

    public static void saveTreeUri(Context c, Uri treeUri, String label) {
        prefs(c).edit()
                .putString(PREF_URI, treeUri.toString())
                .putString(PREF_LABEL, label != null ? label : fallbackNameFromUri(treeUri))
                .apply();
    }

    public static void clearTreeUri(Context c) {
        prefs(c).edit().remove(PREF_URI).remove(PREF_LABEL).apply();
    }

    /** Resolve the local fallback directory (/sdcard/Documents/PeanutsNative/tuning when writable, else app-private). */
    public static File resolveLocalDir(Context c) {
        File pub = new File(PUBLIC_LOCAL_DIR);
        if (isWritableDir(pub)) return pub;
        File ext = c.getExternalFilesDir(null);
        if (ext != null && isWritableDir(ext)) return ext;
        return c.getFilesDir();
    }

    /** Build the active store: SAF wrapped in Fallback(SAF, Local) when a valid SAF URI is saved, else Local. */
    public static TuningStore openStore(Context c) {
        TuningStore.Local local = new TuningStore.Local(resolveLocalDir(c));
        Uri tree = savedTreeUri(c);
        if (tree == null || !hasPersistedReadWrite(c, tree)) return local;
        SafTuningStore saf = new SafTuningStore(c, tree, savedLabel(c));
        return new TuningStore.Fallback(saf, local);
    }

    public static boolean hasPersistedReadWrite(Context c, Uri treeUri) {
        if (c == null || treeUri == null) return false;
        try {
            List<UriPermission> perms = c.getContentResolver().getPersistedUriPermissions();
            if (perms == null) return false;
            for (UriPermission p : perms) {
                if (treeUri.equals(p.getUri()) && p.isReadPermission() && p.isWritePermission()) return true;
            }
        } catch (RuntimeException ignored) {}
        return false;
    }

    public static Intent openTreeIntent() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        i.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADocuments"));
        return i;
    }

    public static void launchPicker(Activity act) {
        if (act == null) return;
        try {
            act.startActivityForResult(openTreeIntent(), REQUEST_PICK_FOLDER);
        } catch (RuntimeException ignored) {}
    }

    /**
     * Handle onActivityResult for {@link #REQUEST_PICK_FOLDER}.
     * Takes persistable R/W URI permission, saves the tree URI, optionally offers to copy
     * existing local tuning files that aren't in the SAF folder yet, and invokes {@code onChanged}.
     */
    public static boolean handlePickerResult(Activity act, int request, int result, Intent data, Runnable onChanged) {
        if (request != REQUEST_PICK_FOLDER) return false;
        if (result != Activity.RESULT_OK || data == null || data.getData() == null) return true;
        Uri tree = data.getData();
        int takeFlags = (data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION));
        if (takeFlags == 0) takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        try {
            act.getContentResolver().takePersistableUriPermission(tree, takeFlags);
        } catch (SecurityException e) {
            return true;
        }
        String name = queryDisplayName(act, tree);
        saveTreeUri(act, tree, name);
        if (onChanged != null) onChanged.run();

        // Offer to copy any existing local tuning files that don't yet exist in the picked SAF folder
        File localDir = resolveLocalDir(act);
        String[] localNames = listLocalTuningFiles(localDir);
        if (localNames.length > 0) {
            SafTuningStore saf = new SafTuningStore(act, tree, name);
            TuningStore.Local local = new TuningStore.Local(localDir);
            List<String> missing = new ArrayList<>();
            for (String fn : localNames) {
                if (local.exists(fn) && !saf.exists(fn)) missing.add(fn);
            }
            if (!missing.isEmpty()) {
                String[] toCopy = missing.toArray(new String[0]);
                new AlertDialog.Builder(act)
                        .setTitle("Copy existing tuning data?")
                        .setMessage("Found " + toCopy.length + " local tuning file(s) not yet in \"" + name + "\". Copy them now?")
                        .setPositiveButton("Copy", (d, w) -> {
                            TuningStore.copyMissing(local, saf, toCopy);
                            if (onChanged != null) onChanged.run();
                        })
                        .setNegativeButton("Skip", null)
                        .show();
            }
        }
        return true;
    }

    private static String[] listLocalTuningFiles(File dir) {
        if (dir == null || !dir.isDirectory()) return new String[0];
        File[] files = dir.listFiles((d, n) ->
                (n.startsWith("last_run_") && n.endsWith(".json"))
                        || (n.startsWith("runs_") && n.endsWith(".jsonl"))
                        || (n.startsWith("combos_") && n.endsWith(".json")));
        if (files == null || files.length == 0) return new String[0];
        String[] names = new String[files.length];
        for (int i = 0; i < files.length; i++) names[i] = files[i].getName();
        return names;
    }

    private static String queryDisplayName(Context c, Uri treeUri) {
        try {
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
            try (Cursor cur = c.getContentResolver().query(docUri,
                    new String[] {DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                if (cur != null && cur.moveToFirst()) {
                    String n = cur.getString(0);
                    if (n != null && !n.isEmpty()) return n;
                }
            }
        } catch (RuntimeException ignored) {}
        return fallbackNameFromUri(treeUri);
    }

    private static String fallbackNameFromUri(Uri treeUri) {
        try {
            String id = DocumentsContract.getTreeDocumentId(treeUri);
            int slash = Math.max(id.lastIndexOf('/'), id.lastIndexOf(':'));
            if (slash >= 0 && slash + 1 < id.length()) return id.substring(slash + 1);
            if (!id.isEmpty()) return id;
        } catch (RuntimeException ignored) {}
        return "Shared folder";
    }

    private static boolean isWritableDir(File dir) {
        if (dir == null) return false;
        if (!dir.exists() && !dir.mkdirs()) return false;
        if (!dir.isDirectory()) return false;
        File probe = new File(dir, ".write_probe");
        try (FileOutputStream out = new FileOutputStream(probe)) {
            out.write('1');
            out.flush();
        } catch (IOException e) {
            probe.delete();
            return false;
        }
        probe.delete();
        return true;
    }

    private Uri rootDocUri() {
        String rootId = DocumentsContract.getTreeDocumentId(treeUri);
        return DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId);
    }

    private Uri findChild(String name) {
        if (name == null || name.isEmpty()) return null;
        try {
            String rootId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootId);
            String[] cols = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME};
            try (Cursor cur = ctx.getContentResolver().query(childrenUri, cols, null, null, null)) {
                if (cur == null) return null;
                while (cur.moveToNext()) {
                    if (name.equals(cur.getString(1))) {
                        return DocumentsContract.buildDocumentUriUsingTree(treeUri, cur.getString(0));
                    }
                }
            }
        } catch (RuntimeException ignored) {}
        return null;
    }

    @Override
    public String readText(String name, int maxBytes) {
        if (!hasPersistedReadWrite(ctx, treeUri)) return null;
        Uri child = findChild(name);
        if (child == null) return null;
        try (InputStream in = ctx.getContentResolver().openInputStream(child)) {
            if (in == null) return null;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int total = 0;
            while (total < maxBytes) {
                int want = Math.min(buf.length, maxBytes - total);
                int n = in.read(buf, 0, want);
                if (n < 0) break;
                bos.write(buf, 0, n);
                total += n;
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    @Override
    public boolean writeText(String name, String content) {
        if (name == null || content == null || !hasPersistedReadWrite(ctx, treeUri)) return false;
        ContentResolver cr = ctx.getContentResolver();
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        String tmpName = name + ".tmp";
        Uri tmpUri = null;
        try {
            Uri root = rootDocUri();
            // Clean up any leftover .tmp from an interrupted write
            Uri staleTmp = findChild(tmpName);
            if (staleTmp != null) {
                try { DocumentsContract.deleteDocument(cr, staleTmp); } catch (RuntimeException ignored) {}
            }
            tmpUri = DocumentsContract.createDocument(cr, root, "application/octet-stream", tmpName);
            if (tmpUri != null) {
                try (OutputStream out = cr.openOutputStream(tmpUri, "wt")) {
                    if (out == null) throw new IOException("openOutputStream returned null");
                    out.write(bytes);
                    out.flush();
                }
                Uri existing = findChild(name);
                if (existing != null) {
                    DocumentsContract.deleteDocument(cr, existing);
                }
                Uri renamed = DocumentsContract.renameDocument(cr, tmpUri, name);
                if (renamed != null) return true;
            }
        } catch (IOException | RuntimeException e) {
            if (tmpUri != null) {
                try { DocumentsContract.deleteDocument(cr, tmpUri); } catch (IOException | RuntimeException ignored) {}
            }
        }
        // Fallback for SAF providers that don't support renameDocument: direct truncate write
        try {
            Uri target = findChild(name);
            if (target == null) {
                target = DocumentsContract.createDocument(cr, rootDocUri(), "application/octet-stream", name);
            }
            if (target == null) return false;
            try (OutputStream out = cr.openOutputStream(target, "wt")) {
                if (out == null) return false;
                out.write(bytes);
                out.flush();
                return true;
            }
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    @Override
    public boolean exists(String name) {
        return hasPersistedReadWrite(ctx, treeUri) && findChild(name) != null;
    }

    @Override
    public String label() { return displayLabel; }
}
