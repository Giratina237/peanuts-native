package dev.peanuts.overlay;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Per-title tuning session accumulator and baseline persistence (last_run_<titleid>.json).
 * Pure Java (no Android framework dependencies) so it can be unit-tested on the JVM.
 */
public final class TuningBaseline {
    /** Minimum active 3D gameplay frames (~30 s at 60 FPS) required before overwriting last_run_<titleid>.json. */
    public static final int MIN_SAVE_FRAMES = 1800;

    /** Noise deadbands for signed delta coloring. */
    public static final float LOCK_NOISE = 0.2f;
    public static final float HEADROOM_NOISE = 0.2f;
    public static final float MARGIN_NOISE = 1.0f;

    /** Delta classification: -1 regression, 0 noise/no-baseline, +1 gain. */
    public static final int DELTA_REGRESS = -1, DELTA_NOISE = 0, DELTA_GAIN = 1;

    public static final class Record {
        public final float avgLock;
        public final float avgHeadroomMs;
        public final float avgHeadroomP50Ms;
        public final float avgMargin;
        public final String driverTag;
        public final int activeFrames;
        public final boolean pinned;

        public Record(float avgLock, float avgHeadroomMs, float avgMargin, String driverTag, int activeFrames, boolean pinned) {
            this(avgLock, avgHeadroomMs, Float.NaN, avgMargin, driverTag, activeFrames, pinned);
        }

        public Record(float avgLock, float avgHeadroomMs, float avgHeadroomP50Ms, float avgMargin, String driverTag, int activeFrames, boolean pinned) {
            this.avgLock = avgLock;
            this.avgHeadroomMs = avgHeadroomMs;
            this.avgHeadroomP50Ms = avgHeadroomP50Ms;
            this.avgMargin = avgMargin;
            this.driverTag = driverTag != null ? driverTag : "";
            this.activeFrames = Math.max(0, activeFrames);
            this.pinned = pinned;
        }
    }

    private Record prev;
    private boolean pinned;
    private double lockSum, headroomSum, headroomP50Sum, marginSum;
    private int samples;
    private int headroomP50Samples;
    private int activeFrames;

    public TuningBaseline(Record previous) {
        this.prev = previous;
        this.pinned = previous != null && previous.pinned;
    }

    public boolean hasPrevious() { return prev != null && prev.activeFrames > 0; }
    public Record previous() { return prev; }
    public boolean isPinned() { return pinned; }
    public void setPinned(boolean pin) { this.pinned = pin; }
    public int samples() { return samples; }
    public int activeFrames() { return activeFrames; }

    /** Active 3D gameplay filter to avoid menu/loading skew. */
    public static boolean isActiveGameplay(float drawsPf, float rpPf) {
        return drawsPf > 40f || rpPf > 10f;
    }

    /** Record one ~1 Hz telemetry sample; ignores menus/loading when draws <= 40 and RP <= 10. */
    public boolean addSample(float lockPct, float headroomMs, float margin, float fps, float dtSec, float drawsPf, float rpPf) {
        return addSample(lockPct, headroomMs, Float.NaN, margin, fps, dtSec, drawsPf, rpPf);
    }

    /** Record one ~1 Hz telemetry sample with optional p50 headroom; ignores menus/loading when draws <= 40 and RP <= 10. */
    public boolean addSample(float lockPct, float headroomMs, float headroomP50Ms, float margin, float fps, float dtSec, float drawsPf, float rpPf) {
        if (!isActiveGameplay(drawsPf, rpPf)) return false;
        if (Float.isNaN(lockPct) || Float.isNaN(headroomMs) || Float.isNaN(margin)) return false;
        lockSum += lockPct;
        headroomSum += headroomMs;
        if (!Float.isNaN(headroomP50Ms)) {
            headroomP50Sum += headroomP50Ms;
            headroomP50Samples++;
        }
        marginSum += margin;
        samples++;
        float clampedDt = Math.max(0.1f, Math.min(2.5f, dtSec));
        int estFrames = fps > 0f ? Math.round(fps * clampedDt) : 0;
        activeFrames += Math.max(1, Math.min(240, estFrames));
        return true;
    }

    public void resetRun() {
        lockSum = 0.0;
        headroomSum = 0.0;
        headroomP50Sum = 0.0;
        marginSum = 0.0;
        samples = 0;
        headroomP50Samples = 0;
        activeFrames = 0;
    }

    public float curAvgLock() { return samples > 0 ? (float) (lockSum / samples) : Float.NaN; }
    public float curAvgHeadroomMs() { return samples > 0 ? (float) (headroomSum / samples) : Float.NaN; }
    public float curAvgHeadroomP50Ms() { return headroomP50Samples > 0 ? (float) (headroomP50Sum / headroomP50Samples) : Float.NaN; }
    public float curAvgMargin() { return samples > 0 ? (float) (marginSum / samples) : Float.NaN; }

    public float deltaLock() { return hasPrevious() && samples > 0 ? curAvgLock() - prev.avgLock : Float.NaN; }
    public float deltaHeadroomMs() { return hasPrevious() && samples > 0 ? curAvgHeadroomMs() - prev.avgHeadroomMs : Float.NaN; }
    public float deltaHeadroomP50Ms() {
        return hasPrevious() && headroomP50Samples > 0 && !Float.isNaN(prev.avgHeadroomP50Ms)
                ? curAvgHeadroomP50Ms() - prev.avgHeadroomP50Ms : Float.NaN;
    }
    public float deltaMargin() { return hasPrevious() && samples > 0 ? curAvgMargin() - prev.avgMargin : Float.NaN; }

    /** Classify a signed delta where higher is better (+1 gain, -1 regression, 0 noise/NaN). */
    public static int classifyDelta(float delta, float noiseThreshold) {
        if (Float.isNaN(delta) || Math.abs(delta) <= noiseThreshold) return DELTA_NOISE;
        return delta > 0f ? DELTA_GAIN : DELTA_REGRESS;
    }

    public static File fileFor(File dir, String titleId) {
        String safe = (titleId == null || titleId.isEmpty()) ? "unknown" : titleId.replaceAll("[^A-Za-z0-9._-]", "_");
        return new File(dir, "last_run_" + safe + ".json");
    }

    /** Load last_run_<titleid>.json if present and valid; returns null otherwise. */
    public static Record load(File file) {
        if (file == null || !file.isFile()) return null;
        try {
            byte[] buf;
            try (FileInputStream in = new FileInputStream(file)) {
                int len = (int) Math.min(file.length(), 65536L);
                buf = new byte[len];
                int off = 0;
                while (off < len) {
                    int n = in.read(buf, off, len - off);
                    if (n < 0) break;
                    off += n;
                }
                if (off == 0) return null;
                return parseJson(new String(buf, 0, off, StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            return null;
        }
    }

    /** Save current run if eligible (!pinned && activeFrames >= MIN_SAVE_FRAMES && samples > 0). Returns true if written. */
    public boolean saveIfEligible(File file, String driverTag) {
        if (file == null || pinned || activeFrames < MIN_SAVE_FRAMES || samples <= 0) return false;
        Record r = new Record(curAvgLock(), curAvgHeadroomMs(), curAvgHeadroomP50Ms(), curAvgMargin(), driverTag, activeFrames, false);
        return write(file, r);
    }

    /** Persist only the pin toggle onto an existing baseline file without overwriting its reference metrics. */
    public boolean savePinState(File file) {
        if (file == null || prev == null) return false;
        Record updated = new Record(prev.avgLock, prev.avgHeadroomMs, prev.avgHeadroomP50Ms, prev.avgMargin, prev.driverTag, prev.activeFrames, pinned);
        prev = updated;
        return write(file, updated);
    }

    public static boolean write(File file, Record r) {
        if (file == null || r == null) return false;
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        String json = toJson(r);
        File tmp = new File(file.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(json.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (IOException e) {
            tmp.delete();
            return false;
        }
        if (tmp.renameTo(file)) return true;
        // Fallback overwrite if rename across filesystem fails
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(json.getBytes(StandardCharsets.UTF_8));
            out.flush();
            tmp.delete();
            return true;
        } catch (IOException e) {
            tmp.delete();
            return false;
        }
    }

    public static String toJson(Record r) {
        String p50Line = Float.isNaN(r.avgHeadroomP50Ms)
                ? ""
                : String.format(Locale.ROOT, "  \"avg_headroom_p50_ms\": %.2f,\n", r.avgHeadroomP50Ms);
        return String.format(Locale.ROOT,
                "{\n  \"avg_lock\": %.2f,\n  \"avg_headroom_ms\": %.2f,\n%s  \"avg_margin\": %.1f,\n  \"driver_tag\": \"%s\",\n  \"active_frames\": %d,\n  \"pinned\": %s\n}\n",
                r.avgLock, r.avgHeadroomMs, p50Line, r.avgMargin, escapeJson(r.driverTag), r.activeFrames, r.pinned ? "true" : "false");
    }

    public static Record parseJson(String s) {
        if (s == null || s.isEmpty()) return null;
        float lock = parseFloat(s, "avg_lock");
        float hr = parseFloat(s, "avg_headroom_ms");
        float hrP50 = parseFloat(s, "avg_headroom_p50_ms");
        float margin = parseFloat(s, "avg_margin");
        int frames = parseInt(s, "active_frames");
        if (Float.isNaN(lock) || Float.isNaN(hr) || Float.isNaN(margin) || frames <= 0) return null;
        String drv = parseString(s, "driver_tag");
        boolean pin = parseBool(s, "pinned");
        return new Record(lock, hr, hrP50, margin, drv, frames, pin);
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') sb.append('\\').append(c);
            else if (c >= 0x20) sb.append(c);
        }
        return sb.toString();
    }

    private static int findKey(String s, String key) {
        String pat = "\"" + key + "\"";
        int i = s.indexOf(pat);
        if (i < 0) return -1;
        int colon = s.indexOf(':', i + pat.length());
        if (colon < 0) return -1;
        int p = colon + 1;
        while (p < s.length() && Character.isWhitespace(s.charAt(p))) p++;
        return p;
    }

    private static float parseFloat(String s, String key) {
        int p = findKey(s, key);
        if (p < 0) return Float.NaN;
        int e = p;
        while (e < s.length()) {
            char c = s.charAt(e);
            if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') e++;
            else break;
        }
        if (e == p) return Float.NaN;
        try { return Float.parseFloat(s.substring(p, e)); } catch (NumberFormatException ex) { return Float.NaN; }
    }

    private static int parseInt(String s, String key) {
        float f = parseFloat(s, key);
        return Float.isNaN(f) ? 0 : Math.round(f);
    }

    private static boolean parseBool(String s, String key) {
        int p = findKey(s, key);
        return p >= 0 && s.startsWith("true", p);
    }

    private static String parseString(String s, String key) {
        int p = findKey(s, key);
        if (p < 0 || p >= s.length() || s.charAt(p) != '"') return "";
        StringBuilder sb = new StringBuilder();
        for (int i = p + 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) { sb.append(s.charAt(++i)); continue; }
            if (c == '"') break;
            sb.append(c);
        }
        return sb.toString();
    }
}
