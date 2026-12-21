package dev.peanuts.overlay;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Minimal persistence abstraction for TuningBaseline files
 * (last_run_<titleid>.json, runs_<titleid>.jsonl, combos_<titleid>.json).
 * Pure Java so Local, Fallback, and mock SAF stores can be unit-tested on the JVM.
 */
public interface TuningStore {
    /** Read UTF-8 text of a named file up to maxBytes, or null if absent/unreadable. */
    String readText(String name, int maxBytes);

    /** Atomically (or safely) write UTF-8 text to a named file. Returns true on success. */
    boolean writeText(String name, String content);

    /** Returns true if the named file exists in this store. */
    boolean exists(String name);

    /** Human-readable label for UI display (e.g. "Local (default)" or SAF folder name). */
    String label();

    /** Copy files that exist in {@code from} and do not yet exist in {@code to}. Returns number copied. */
    static int copyMissing(TuningStore from, TuningStore to, String[] names) {
        if (from == null || to == null || names == null) return 0;
        int copied = 0;
        for (String name : names) {
            if (name == null || name.isEmpty()) continue;
            if (!from.exists(name) || to.exists(name)) continue;
            String text = from.readText(name, 4 * 1024 * 1024);
            if (text != null && to.writeText(name, text)) copied++;
        }
        return copied;
    }

    /** Local filesystem directory store with atomic .tmp -> rename writes. */
    final class Local implements TuningStore {
        private final File dir;
        private final String displayLabel;

        public Local(File dir) {
            this(dir, "Local (default)");
        }

        public Local(File dir, String displayLabel) {
            this.dir = dir;
            this.displayLabel = displayLabel != null ? displayLabel : "Local (default)";
        }

        public File dir() { return dir; }

        @Override
        public String readText(String name, int maxBytes) {
            if (dir == null || name == null) return null;
            File file = new File(dir, name);
            if (!file.isFile()) return null;
            try (FileInputStream in = new FileInputStream(file)) {
                int len = (int) Math.min(file.length(), maxBytes);
                if (len <= 0) return "";
                byte[] buf = new byte[len];
                int off = 0;
                while (off < len) {
                    int n = in.read(buf, off, len - off);
                    if (n < 0) break;
                    off += n;
                }
                return new String(buf, 0, off, StandardCharsets.UTF_8);
            } catch (IOException e) {
                return null;
            }
        }

        @Override
        public boolean writeText(String name, String content) {
            if (dir == null || name == null || content == null) return false;
            if (!dir.exists() && !dir.mkdirs()) return false;
            File file = new File(dir, name);
            File tmp = new File(file.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(content.getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (IOException e) {
                tmp.delete();
                return false;
            }
            if (tmp.renameTo(file)) return true;
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(content.getBytes(StandardCharsets.UTF_8));
                out.flush();
                tmp.delete();
                return true;
            } catch (IOException e) {
                tmp.delete();
                return false;
            }
        }

        @Override
        public boolean exists(String name) {
            return dir != null && name != null && new File(dir, name).isFile();
        }

        @Override
        public String label() { return displayLabel; }
    }

    /**
     * Routes reads and writes to {@code primary} (e.g. SAF tree store), gracefully falling back
     * to {@code fallback} (local directory store) if permissions are revoked, the URI is missing,
     * or any read/write throws or fails.
     */
    final class Fallback implements TuningStore {
        private final TuningStore primary;
        private final TuningStore fallback;
        private boolean fellBack;

        public Fallback(TuningStore primary, TuningStore fallback) {
            this.primary = primary;
            this.fallback = fallback;
        }

        public boolean fellBack() { return fellBack; }

        @Override
        public String readText(String name, int maxBytes) {
            if (primary != null && !fellBack) {
                try {
                    String s = primary.readText(name, maxBytes);
                    if (s != null) return s;
                } catch (RuntimeException e) {
                    fellBack = true;
                }
            }
            return fallback != null ? fallback.readText(name, maxBytes) : null;
        }

        @Override
        public boolean writeText(String name, String content) {
            if (primary != null && !fellBack) {
                try {
                    if (primary.writeText(name, content)) return true;
                    fellBack = true;
                } catch (RuntimeException e) {
                    fellBack = true;
                }
            }
            return fallback != null && fallback.writeText(name, content);
        }

        @Override
        public boolean exists(String name) {
            if (primary != null && !fellBack) {
                try {
                    if (primary.exists(name)) return true;
                } catch (RuntimeException e) {
                    fellBack = true;
                }
            }
            return fallback != null && fallback.exists(name);
        }

        @Override
        public String label() {
            if (primary != null && !fellBack) return primary.label();
            return fallback != null ? fallback.label() : "Local (default)";
        }
    }
}
