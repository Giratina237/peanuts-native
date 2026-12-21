package dev.peanuts.overlay;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Per-title tuning session accumulator and persistence:
 * - last_run_<titleid>.json: latest unpinned baseline for live HUD deltas
 * - runs_<titleid>.jsonl: append-only per-run log (all valid runs >= MIN_SAVE_FRAMES)
 * - combos_<titleid>.json: frame-weighted aggregates keyed by "<app_version>|<driver_tag>"
 *
 * Pure Java (no Android framework dependencies) so it can be unit-tested on the JVM.
 */
public final class TuningBaseline {
    public static final int SCHEMA = 1;

    /** Minimum active 3D gameplay frames (~10 s at 60 FPS) required before persisting a run. */
    public static final int MIN_SAVE_FRAMES = 600;

    /** Noise deadbands for signed delta coloring. */
    public static final float LOCK_NOISE = 0.2f;
    public static final float HEADROOM_NOISE = 0.2f;
    public static final float MARGIN_NOISE = 1.0f;

    /** Delta classification: -1 regression, 0 noise/no-baseline, +1 gain. */
    public static final int DELTA_REGRESS = -1, DELTA_NOISE = 0, DELTA_GAIN = 1;

    public static final class Record {
        public final float avgLock;
        public final float avgHeadroomMs;      // p90 headroom (ms)
        public final float avgHeadroomP50Ms;   // p50 headroom (ms), NaN if unavailable
        public final float avgMargin;
        public final String appVersion;
        public final String driverTag;
        public final int activeFrames;
        public final boolean pinned;

        public Record(float avgLock, float avgHeadroomMs, float avgMargin, String driverTag, int activeFrames, boolean pinned) {
            this(avgLock, avgHeadroomMs, Float.NaN, avgMargin, "", driverTag, activeFrames, pinned);
        }

        public Record(float avgLock, float avgHeadroomMs, float avgHeadroomP50Ms, float avgMargin, String driverTag, int activeFrames, boolean pinned) {
            this(avgLock, avgHeadroomMs, avgHeadroomP50Ms, avgMargin, "", driverTag, activeFrames, pinned);
        }

        public Record(float avgLock, float avgHeadroomMs, float avgHeadroomP50Ms, float avgMargin,
                      String appVersion, String driverTag, int activeFrames, boolean pinned) {
            this.avgLock = avgLock;
            this.avgHeadroomMs = avgHeadroomMs;
            this.avgHeadroomP50Ms = avgHeadroomP50Ms;
            this.avgMargin = avgMargin;
            this.appVersion = appVersion != null ? appVersion : "";
            this.driverTag = driverTag != null ? driverTag : "";
            this.activeFrames = Math.max(0, activeFrames);
            this.pinned = pinned;
        }
    }

    public static final class RunEntry {
        public final String ts;
        public final String appVersion;
        public final String driverTag;
        public final int activeFrames;
        public final float avgLock;
        public final float avgHeadroomP50Ms;
        public final float avgHeadroomP90Ms;
        public final float avgMargin;

        public RunEntry(String ts, String appVersion, String driverTag, int activeFrames,
                        float avgLock, float avgHeadroomP50Ms, float avgHeadroomP90Ms, float avgMargin) {
            this.ts = ts != null ? ts : "";
            this.appVersion = appVersion != null ? appVersion : "";
            this.driverTag = driverTag != null ? driverTag : "";
            this.activeFrames = Math.max(0, activeFrames);
            this.avgLock = avgLock;
            this.avgHeadroomP50Ms = avgHeadroomP50Ms;
            this.avgHeadroomP90Ms = avgHeadroomP90Ms;
            this.avgMargin = avgMargin;
        }
    }

    public static final class ComboStats {
        public final String appVersion;
        public final String driverTag;
        public final int runs;
        public final long activeFrames;
        public final float avgLock;
        public final float avgHeadroomP50Ms;
        public final float avgHeadroomP90Ms;
        public final float avgMargin;
        public final String lastTs;

        public ComboStats(String appVersion, String driverTag, int runs, long activeFrames,
                          float avgLock, float avgHeadroomP50Ms, float avgHeadroomP90Ms, float avgMargin, String lastTs) {
            this.appVersion = appVersion != null ? appVersion : "";
            this.driverTag = driverTag != null ? driverTag : "";
            this.runs = Math.max(0, runs);
            this.activeFrames = Math.max(0L, activeFrames);
            this.avgLock = avgLock;
            this.avgHeadroomP50Ms = avgHeadroomP50Ms;
            this.avgHeadroomP90Ms = avgHeadroomP90Ms;
            this.avgMargin = avgMargin;
            this.lastTs = lastTs != null ? lastTs : "";
        }
    }

    private Record prev;
    private boolean pinned;
    private boolean runLogged;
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
        runLogged = false;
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

    public static String safeTitleId(String titleId) {
        return (titleId == null || titleId.isEmpty()) ? "unknown" : titleId.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    public static String lastRunName(String titleId) {
        return "last_run_" + safeTitleId(titleId) + ".json";
    }

    public static String runsName(String titleId) {
        return "runs_" + safeTitleId(titleId) + ".jsonl";
    }

    public static String combosName(String titleId) {
        return "combos_" + safeTitleId(titleId) + ".json";
    }

    public static String[] allNamesFor(String titleId) {
        return new String[] { lastRunName(titleId), runsName(titleId), combosName(titleId) };
    }

    public static File fileFor(File dir, String titleId) {
        return new File(dir, lastRunName(titleId));
    }

    public static File runsFileFor(File dir, String titleId) {
        return new File(dir, runsName(titleId));
    }

    public static File combosFileFor(File dir, String titleId) {
        return new File(dir, combosName(titleId));
    }

    public static String comboKey(String appVersion, String driverTag) {
        return (appVersion != null ? appVersion : "") + "|" + (driverTag != null ? driverTag : "");
    }

    public static String utcNowIso() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
        sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
        return sdf.format(new Date());
    }

    /** Load last_run_<titleid>.json from a TuningStore if present and valid; returns null otherwise. */
    public static Record load(TuningStore store, String titleId) {
        if (store == null) return null;
        String text = store.readText(lastRunName(titleId), 65536);
        return text != null ? parseJson(text) : null;
    }

    /** Load last_run_<titleid>.json if present and valid; returns null otherwise. */
    public static Record load(File file) {
        String text = readText(file, 65536);
        return text != null ? parseJson(text) : null;
    }

    /** Periodic checkpoint for last_run_<titleid>.json only via TuningStore (no duplicate runs/combos logging). */
    public boolean checkpointBaseline(TuningStore store, String titleId, String appVersion, String driverTag) {
        if (store == null || pinned || activeFrames < MIN_SAVE_FRAMES || samples <= 0) return false;
        Record r = new Record(curAvgLock(), curAvgHeadroomMs(), curAvgHeadroomP50Ms(), curAvgMargin(),
                appVersion, driverTag, activeFrames, false);
        return store.writeText(lastRunName(titleId), toJson(r));
    }

    /** Periodic checkpoint for last_run_<titleid>.json only (no duplicate runs/combos logging). */
    public boolean checkpointBaseline(File file, String appVersion, String driverTag) {
        if (file == null || pinned || activeFrames < MIN_SAVE_FRAMES || samples <= 0) return false;
        Record r = new Record(curAvgLock(), curAvgHeadroomMs(), curAvgHeadroomP50Ms(), curAvgMargin(),
                appVersion, driverTag, activeFrames, false);
        return write(file, r);
    }

    /** Backward-compatible helper delegating to checkpointBaseline. */
    public boolean saveIfEligible(File file, String driverTag) {
        return checkpointBaseline(file, "", driverTag);
    }

    /**
     * Finalize a completed run via TuningStore on stop/exit:
     * - Updates last_run_<titleid>.json if !pinned and activeFrames >= MIN_SAVE_FRAMES.
     * - Appends once to runs_<titleid>.jsonl and updates combos_<titleid>.json even when pinned.
     */
    public boolean finishRun(TuningStore store, String titleId, String appVersion, String driverTag, String ts) {
        if (store == null || activeFrames < MIN_SAVE_FRAMES || samples <= 0) return false;
        boolean wrote = false;
        if (!pinned) {
            wrote |= checkpointBaseline(store, titleId, appVersion, driverTag);
        }
        if (!runLogged) {
            RunEntry entry = new RunEntry(
                    ts != null && !ts.isEmpty() ? ts : utcNowIso(),
                    appVersion, driverTag, activeFrames,
                    curAvgLock(), curAvgHeadroomP50Ms(), curAvgHeadroomMs(), curAvgMargin());
            boolean loggedRun = appendRunLine(store, runsName(titleId), entry);
            boolean loggedCombo = updateCombos(store, combosName(titleId), entry);
            if (loggedRun || loggedCombo) {
                runLogged = true;
                wrote = true;
            }
        }
        return wrote;
    }

    /** Finalize a completed run into a local directory. */
    public boolean finishRun(File dir, String titleId, String appVersion, String driverTag, String ts) {
        return dir != null && finishRun(new TuningStore.Local(dir), titleId, appVersion, driverTag, ts);
    }

    /** Persist only the pin toggle via TuningStore without overwriting reference metrics. */
    public boolean savePinState(TuningStore store, String titleId) {
        if (store == null || prev == null) return false;
        Record updated = new Record(prev.avgLock, prev.avgHeadroomMs, prev.avgHeadroomP50Ms, prev.avgMargin,
                prev.appVersion, prev.driverTag, prev.activeFrames, pinned);
        prev = updated;
        return store.writeText(lastRunName(titleId), toJson(updated));
    }

    /** Persist only the pin toggle onto an existing baseline file without overwriting its reference metrics. */
    public boolean savePinState(File file) {
        if (file == null || prev == null) return false;
        Record updated = new Record(prev.avgLock, prev.avgHeadroomMs, prev.avgHeadroomP50Ms, prev.avgMargin,
                prev.appVersion, prev.driverTag, prev.activeFrames, pinned);
        prev = updated;
        return write(file, updated);
    }

    public static boolean write(File file, Record r) {
        if (file == null || r == null) return false;
        return writeTextAtomic(file, toJson(r));
    }

    public static boolean appendRunLine(TuningStore store, String name, RunEntry entry) {
        if (store == null || name == null || entry == null) return false;
        String existing = store.readText(name, 4 * 1024 * 1024);
        String line = toJsonLine(entry) + "\n";
        String next = (existing == null || existing.isEmpty()) ? line
                : (existing.endsWith("\n") ? existing + line : existing + "\n" + line);
        return store.writeText(name, next);
    }

    public static boolean appendRunLine(File file, RunEntry entry) {
        if (file == null || entry == null) return false;
        return appendRunLine(new TuningStore.Local(file.getParentFile()), file.getName(), entry);
    }

    public static boolean updateCombos(TuningStore store, String name, RunEntry entry) {
        if (store == null || name == null || entry == null || entry.activeFrames <= 0) return false;
        Map<String, ComboStats> map = loadCombos(store, name);
        String key = comboKey(entry.appVersion, entry.driverTag);
        ComboStats merged = mergeCombo(map.get(key), entry);
        map.put(key, merged);
        return writeCombos(store, name, map);
    }

    public static boolean updateCombos(File file, RunEntry entry) {
        if (file == null || entry == null || entry.activeFrames <= 0) return false;
        return updateCombos(new TuningStore.Local(file.getParentFile()), file.getName(), entry);
    }

    public static ComboStats mergeCombo(ComboStats prev, RunEntry run) {
        if (prev == null || prev.activeFrames <= 0) {
            return new ComboStats(run.appVersion, run.driverTag, 1, run.activeFrames,
                    run.avgLock, run.avgHeadroomP50Ms, run.avgHeadroomP90Ms, run.avgMargin, run.ts);
        }
        long f0 = prev.activeFrames;
        long f1 = run.activeFrames;
        long ft = f0 + f1;
        float lock = (float) ((prev.avgLock * (double) f0 + run.avgLock * (double) f1) / (double) ft);
        float p90 = (float) ((prev.avgHeadroomP90Ms * (double) f0 + run.avgHeadroomP90Ms * (double) f1) / (double) ft);
        float margin = (float) ((prev.avgMargin * (double) f0 + run.avgMargin * (double) f1) / (double) ft);
        float p50;
        if (Float.isNaN(prev.avgHeadroomP50Ms)) p50 = run.avgHeadroomP50Ms;
        else if (Float.isNaN(run.avgHeadroomP50Ms)) p50 = prev.avgHeadroomP50Ms;
        else p50 = (float) ((prev.avgHeadroomP50Ms * (double) f0 + run.avgHeadroomP50Ms * (double) f1) / (double) ft);
        return new ComboStats(run.appVersion, run.driverTag, prev.runs + 1, ft, lock, p50, p90, margin, run.ts);
    }

    public static Map<String, ComboStats> loadCombos(TuningStore store, String name) {
        String text = store != null ? store.readText(name, 1024 * 1024) : null;
        return parseCombosJson(text);
    }

    public static Map<String, ComboStats> loadCombos(File file) {
        String text = readText(file, 1024 * 1024);
        return parseCombosJson(text);
    }

    public static boolean writeCombos(TuningStore store, String name, Map<String, ComboStats> combos) {
        if (store == null || name == null || combos == null) return false;
        return store.writeText(name, toCombosJson(combos));
    }

    public static boolean writeCombos(File file, Map<String, ComboStats> combos) {
        if (file == null || combos == null) return false;
        return writeTextAtomic(file, toCombosJson(combos));
    }

    public static String toJson(Record r) {
        return String.format(Locale.ROOT,
                "{\n  \"schema\": %d,\n  \"app_version\": \"%s\",\n  \"driver_tag\": \"%s\",\n  \"active_frames\": %d,\n  \"avg_lock\": %.2f,\n  \"avg_headroom_p50_ms\": %s,\n  \"avg_headroom_ms\": %.2f,\n  \"avg_headroom_p90_ms\": %.2f,\n  \"avg_margin\": %.1f,\n  \"pinned\": %s\n}\n",
                SCHEMA, escapeJson(r.appVersion), escapeJson(r.driverTag), r.activeFrames,
                r.avgLock, fmtNullableFloat(r.avgHeadroomP50Ms, "%.2f"),
                r.avgHeadroomMs, r.avgHeadroomMs, r.avgMargin, r.pinned ? "true" : "false");
    }

    public static String toJsonLine(RunEntry e) {
        return String.format(Locale.ROOT,
                "{\"schema\":%d,\"ts\":\"%s\",\"app_version\":\"%s\",\"driver_tag\":\"%s\",\"active_frames\":%d,\"avg_lock\":%.2f,\"avg_headroom_p50_ms\":%s,\"avg_headroom_p90_ms\":%.2f,\"avg_margin\":%.1f}",
                SCHEMA, escapeJson(e.ts), escapeJson(e.appVersion), escapeJson(e.driverTag), e.activeFrames,
                e.avgLock, fmtNullableFloat(e.avgHeadroomP50Ms, "%.2f"), e.avgHeadroomP90Ms, e.avgMargin);
    }

    public static String toCombosJson(Map<String, ComboStats> combos) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n  \"schema\": ").append(SCHEMA).append(",\n  \"combos\": {");
        boolean first = true;
        for (Map.Entry<String, ComboStats> e : combos.entrySet()) {
            ComboStats c = e.getValue();
            if (c == null) continue;
            if (!first) sb.append(',');
            first = false;
            sb.append("\n    \"").append(escapeJson(e.getKey())).append("\": {\n");
            sb.append("      \"app_version\": \"").append(escapeJson(c.appVersion)).append("\",\n");
            sb.append("      \"driver_tag\": \"").append(escapeJson(c.driverTag)).append("\",\n");
            sb.append("      \"runs\": ").append(c.runs).append(",\n");
            sb.append("      \"active_frames\": ").append(c.activeFrames).append(",\n");
            sb.append(String.format(Locale.ROOT, "      \"avg_lock\": %.2f,\n", c.avgLock));
            sb.append("      \"avg_headroom_p50_ms\": ").append(fmtNullableFloat(c.avgHeadroomP50Ms, "%.2f")).append(",\n");
            sb.append(String.format(Locale.ROOT, "      \"avg_headroom_p90_ms\": %.2f,\n", c.avgHeadroomP90Ms));
            sb.append(String.format(Locale.ROOT, "      \"avg_margin\": %.1f,\n", c.avgMargin));
            sb.append("      \"last_ts\": \"").append(escapeJson(c.lastTs)).append("\"\n");
            sb.append("    }");
        }
        sb.append(first ? "}\n}\n" : "\n  }\n}\n");
        return sb.toString();
    }

    public static Record parseJson(String s) {
        if (s == null || s.isEmpty()) return null;
        float lock = parseFloat(s, "avg_lock");
        float hr = parseFloat(s, "avg_headroom_p90_ms");
        if (Float.isNaN(hr)) hr = parseFloat(s, "avg_headroom_ms");
        float hrP50 = parseFloat(s, "avg_headroom_p50_ms");
        float margin = parseFloat(s, "avg_margin");
        int frames = parseInt(s, "active_frames");
        if (Float.isNaN(lock) || Float.isNaN(hr) || Float.isNaN(margin) || frames <= 0) return null;
        String appVer = parseString(s, "app_version");
        String drv = parseString(s, "driver_tag");
        boolean pin = parseBool(s, "pinned");
        return new Record(lock, hr, hrP50, margin, appVer, drv, frames, pin);
    }

    public static Map<String, ComboStats> parseCombosJson(String s) {
        Map<String, ComboStats> out = new LinkedHashMap<>();
        if (s == null || s.isEmpty()) return out;
        int combosPos = findKey(s, "combos");
        if (combosPos < 0 || combosPos >= s.length() || s.charAt(combosPos) != '{') return out;
        int combosEnd = findMatchingBrace(s, combosPos);
        if (combosEnd < 0) return out;

        int i = combosPos + 1;
        while (i < combosEnd) {
            i = skipWsAndCommas(s, i, combosEnd);
            if (i >= combosEnd || s.charAt(i) != '"') break;
            int[] keyEnd = new int[1];
            String key = readJsonString(s, i, keyEnd);
            i = skipWs(s, keyEnd[0], combosEnd);
            if (i >= combosEnd || s.charAt(i) != ':') break;
            i = skipWs(s, i + 1, combosEnd);
            if (i >= combosEnd || s.charAt(i) != '{') {
                // Unknown non-object value: skip to next comma or end
                i = skipJsonValue(s, i, combosEnd);
                continue;
            }
            int objEnd = findMatchingBrace(s, i);
            if (objEnd < 0 || objEnd > combosEnd) break;
            String obj = s.substring(i, objEnd + 1);
            String appVer = parseString(obj, "app_version");
            String drv = parseString(obj, "driver_tag");
            int runs = parseInt(obj, "runs");
            long frames = parseLong(obj, "active_frames");
            float lock = parseFloat(obj, "avg_lock");
            float p50 = parseFloat(obj, "avg_headroom_p50_ms");
            float p90 = parseFloat(obj, "avg_headroom_p90_ms");
            if (Float.isNaN(p90)) p90 = parseFloat(obj, "avg_headroom_ms");
            float margin = parseFloat(obj, "avg_margin");
            String lastTs = parseString(obj, "last_ts");
            if (runs > 0 && frames > 0 && !Float.isNaN(lock) && !Float.isNaN(p90) && !Float.isNaN(margin)) {
                out.put(key, new ComboStats(appVer, drv, runs, frames, lock, p50, p90, margin, lastTs));
            }
            i = objEnd + 1;
        }
        return out;
    }

    private static String readText(File file, int maxBytes) {
        if (file == null || !file.isFile()) return null;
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

    private static boolean writeTextAtomic(File file, String content) {
        if (file == null || content == null) return false;
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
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

    private static String fmtNullableFloat(float v, String fmt) {
        return Float.isNaN(v) ? "null" : String.format(Locale.ROOT, fmt, v);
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
        int from = 0;
        while (true) {
            int i = s.indexOf(pat, from);
            if (i < 0) return -1;
            int p = skipWs(s, i + pat.length(), s.length());
            if (p < s.length() && s.charAt(p) == ':') {
                return skipWs(s, p + 1, s.length());
            }
            from = i + pat.length();
        }
    }

    private static int skipWs(String s, int i, int end) {
        while (i < end && Character.isWhitespace(s.charAt(i))) i++;
        return i;
    }

    private static int skipWsAndCommas(String s, int i, int end) {
        while (i < end && (Character.isWhitespace(s.charAt(i)) || s.charAt(i) == ',')) i++;
        return i;
    }

    private static int findMatchingBrace(String s, int openIdx) {
        int depth = 0;
        boolean inStr = false;
        for (int i = openIdx; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inStr) {
                if (c == '\\') i++;
                else if (c == '"') inStr = false;
            } else {
                if (c == '"') inStr = true;
                else if (c == '{') depth++;
                else if (c == '}') {
                    depth--;
                    if (depth == 0) return i;
                }
            }
        }
        return -1;
    }

    private static int skipJsonValue(String s, int i, int end) {
        if (i >= end) return end;
        char c = s.charAt(i);
        if (c == '"') {
            int[] next = new int[1];
            readJsonString(s, i, next);
            return Math.min(next[0], end);
        }
        if (c == '{') {
            int close = findMatchingBrace(s, i);
            return close >= 0 ? close + 1 : end;
        }
        while (i < end && s.charAt(i) != ',' && s.charAt(i) != '}') i++;
        return i;
    }

    private static String readJsonString(String s, int quoteIdx, int[] endOut) {
        StringBuilder sb = new StringBuilder();
        int i = quoteIdx + 1;
        while (i < s.length()) {
            char c = s.charAt(i++);
            if (c == '\\' && i < s.length()) {
                sb.append(s.charAt(i++));
                continue;
            }
            if (c == '"') break;
            sb.append(c);
        }
        if (endOut != null) endOut[0] = i;
        return sb.toString();
    }

    private static float parseFloat(String s, String key) {
        int p = findKey(s, key);
        if (p < 0 || p >= s.length() || s.startsWith("null", p)) return Float.NaN;
        int e = p;
        while (e < s.length()) {
            char c = s.charAt(e);
            if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') e++;
            else break;
        }
        if (e == p) return Float.NaN;
        try { return Float.parseFloat(s.substring(p, e)); } catch (NumberFormatException ex) { return Float.NaN; }
    }

    private static long parseLong(String s, String key) {
        int p = findKey(s, key);
        if (p < 0 || p >= s.length() || s.startsWith("null", p)) return 0L;
        int e = p;
        while (e < s.length()) {
            char c = s.charAt(e);
            if ((c >= '0' && c <= '9') || c == '-' || c == '+') e++;
            else break;
        }
        if (e == p) return 0L;
        try { return Long.parseLong(s.substring(p, e)); } catch (NumberFormatException ex) { return 0L; }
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
        return readJsonString(s, p, null);
    }
}
