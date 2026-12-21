package dev.peanuts.overlay;   // PEANUTS: the stats temperature labelled TEMP (0.1.8)

public final class FrameStatsJvmTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void main(String[] a) throws Exception {
        float[] f = new float[100];
        for (int i = 0; i < 99; i++) f[i] = 33.3f;
        f[99] = 100f;
        check(Math.abs(FrameStats.median(f, 100) - 33.3f) < 1e-4, "median");
        check(Math.abs(FrameStats.median(new float[] {1, 2, 3, 4}, 4) - 2.5f) < 1e-4, "median even");
        check(Float.isNaN(FrameStats.median(f, 0)), "median empty");
        check(Math.abs(FrameStats.onePercentLowFps(f, 100) - 1000f / 33.3f) < 1e-2, "1% low: one hitch in 100 is not the low");
        check(Math.abs(FrameStats.onePercentLowFps(f, 100) - 30f) < 0.1f, "1% low ~ 30 fps at a steady 30");
        check(Float.isNaN(FrameStats.onePercentLowFps(f, 9)), "n < 10");
        check(Math.abs(FrameStats.onePercentLowFps(f, 10) - 1000f / 33.3f) < 1e-2, "small n");
        float[] h = new float[100];
        for (int i = 0; i < 90; i++) h[i] = 33.3f;
        for (int i = 90; i < 100; i++) h[i] = 100f;
        check(Math.abs(FrameStats.onePercentLowFps(h, 100) - 10f) < 1e-3, "1% low: 10 hitches in 100 give 10 fps");
        float[] u = new float[512];
        for (int i = 0; i < 512; i++) u[i] = 33.3f;
        u[7] = 400f;
        check(Math.abs(FrameStats.onePercentLowFps(u, 512) - 1000f / 33.3f) < 1e-2, "1% low: a single hitch in 512 frames");
        check(FrameStats.shortDriver("Turnip 27.0.0-R2 (Vulkan 1.4.367)").equals("Turnip 27.0.0-R2"), "driver: drop parenthesis");
        check(FrameStats.shortDriver("Turnip (27.0.0)").equals("Turnip 27.0.0"), "driver: join when no digit before");
        check(FrameStats.shortDriver("  System  ").equals("System"), "driver: trim");
        check(FrameStats.shortDriver(null).isEmpty(), "driver: null");
        check(FrameStats.shortDriver("(27.0.0)").equals("27.0.0"), "driver: only parenthesis");
        check(FrameStats.shortDriver("Adreno (TM) 750").equals("TM 750"), "driver: parenthesis after a digit-free word, text after kept, Adreno dropped");
        check(FrameStats.shortDriver("Turnip Adreno Driver T30 (@Mr_Purple_666) (26.3.0-T30-1.4.359)").equals("Turnip T30"), "driver: name with author and version groups");
        check(FrameStats.shortDriver("Qualcomm 842.44").equals("Qualcomm 842.44"), "driver: plain name unchanged");
        check(FrameStats.shortDriver("").isEmpty(), "driver: empty");
        check(FrameStats.shortDriver("Turnip 27.0.0 (Vulkan 1.4)").equals("Turnip 27.0.0"), "driver: parenthesis after a digit");
        String cut = FrameStats.shortDriver("Turnip Open Source Driver Mesa 25");
        check(cut.length() == FrameStats.MAX_DRIVER && cut.endsWith("…"), "driver: capped with ellipsis");
        check(cut.equals("Turnip Open Sourc…"), "driver: cap is 17 chars then the ellipsis");
        check(FrameStats.shortDriver("Exactly eighteen!!").equals("Exactly eighteen!!"), "driver: 18 chars kept");
        check(FrameStats.level(33.3f, 33.3f) == 0 && FrameStats.level(38f, 33.3f) == 0, "green");
        check(FrameStats.level(39f, 33.3f) == 1 && FrameStats.level(66f, 33.3f) == 1, "yellow");
        check(FrameStats.level(66.6f, 33.3f) == 2 && FrameStats.level(100f, 33.3f) == 2, "red");
        check(FrameStats.lowLevel(49f, 16.7f) == 0 && FrameStats.lowLevel(45f, 16.7f) == 0, "1% low: smooth play stays white");
        check(FrameStats.lowLevel(44f, 16.7f) == 1 && FrameStats.lowLevel(31f, 16.7f) == 1, "1% low: orange below 75 %");
        check(FrameStats.lowLevel(29f, 16.7f) == 2, "1% low: red at half");
        String p1 = FrameStats.placeholder(f, 52, 48, 33.3f), p2 = FrameStats.placeholder(f, 52, 47, 33.3f);
        check(p1.length() == 48, "placeholder length");
        float[] g = f.clone();
        g[60] = 50f;
        check(!p1.equals(FrameStats.placeholder(g, 52, 48, 33.3f)), "placeholder changes with data");
        check(!p1.equals(p2), "placeholder changes with count");
        char c = p1.charAt(47);
        check(FrameStats.levelOf(c) == 2 && FrameStats.bucketOf(c) == 7, "decode red top bar");
        check(FrameStats.levelOf(p1.charAt(0)) == 0, "decode green");
        check(FrameStats.batteryLevel(30f) == 0 && FrameStats.batteryLevel(42f) == 0 && FrameStats.batteryLevel(Float.NaN) == 0, "bat: normal up to 42");
        check(FrameStats.batteryLevel(42.5f) == 1 && FrameStats.batteryLevel(45f) == 1, "bat: yellow above 42 up to 45");
        check(FrameStats.batteryLevel(45.5f) == 2, "bat: red above 45");
        check(FrameStats.ramLevel(50, 100, false) == 0 && FrameStats.ramLevel(85, 100, false) == 0, "ram: normal up to 85 %");
        check(FrameStats.ramLevel(86, 100, false) == 1, "ram: yellow above 85 %");
        check(FrameStats.ramLevel(10, 100, true) == 2 && FrameStats.ramLevel(10, 100, false) == 0, "ram: red when low memory");
        check(FrameStats.ramLevel(0, 0, false) == 0, "ram: no total");
        check(FrameStats.powerText(5.43f, false).equals(" 5.4W"), "power: unplugged");
        check(FrameStats.powerText(5.43f, true).isEmpty(), "power: hidden when charging");
        check(FrameStats.powerText(Float.NaN, false).isEmpty() && FrameStats.powerText(0f, false).isEmpty(), "power: invalid");
        check(FrameStats.latencyText(28.44f).equals("28.4 ms"), "latency: valid ms");
        check(FrameStats.latencyText(0f).equals("0.0 ms"), "latency: zero ms");
        check(FrameStats.latencyText(-1f).equals("--") && FrameStats.latencyText(Float.NaN).equals("--"), "latency: unsupported/warming fallback");
        check(FrameStats.gpuText(11.24f, true, 82, 587).equals("82% 587M 11.2ms"), "gpu: full");
        check(FrameStats.gpuText(11.24f, true, -1, -1).equals("11.2 ms"), "gpu: ms only");
        check(FrameStats.gpuText(11.24f, true, -1, 0).equals("11.2 ms"), "gpu: zero clock ignored");
        check(FrameStats.gpuText(-1f, false, 82, 587).equals("82% 587M"), "gpu: load and clock only");
        check(FrameStats.gpuText(-1f, false, -1, -1).isEmpty(), "gpu: nothing readable");
        float mBase = FrameStats.gpuMargin(9.28f, 17.84f, 16.667f);
        check(Math.abs(mBase - 13.3f) < 0.2f, "gpuMargin: MK8D baseline ~13.3, got " + mBase);
        check(Math.abs(FrameStats.gpuMargin(0f, 0f, 16.667f) - 100f) < 1e-4, "gpuMargin: 0/0 -> 100");
        check(Math.abs(FrameStats.gpuMargin(20f, 25f, 16.667f)) < 1e-4, "gpuMargin: clamped at 0");
        check(Float.isNaN(FrameStats.gpuMargin(Float.NaN, 10f, 16.667f)), "gpuMargin: NaN p50");
        check(Float.isNaN(FrameStats.gpuMargin(5f, -1f, 16.667f)), "gpuMargin: negative p90");
        check(Float.isNaN(FrameStats.gpuMargin(5f, 10f, 0f)), "gpuMargin: zero target");
        check(FrameStats.thermalLevel(0, 0.4f, 2) == 0, "thermalLevel: green");
        check(FrameStats.thermalLevel(0, 0.9f, 0) == 1, "thermalLevel: yellow by headroom");
        check(FrameStats.thermalLevel(1, Float.NaN, 0) == 1, "thermalLevel: yellow by status");
        check(FrameStats.thermalLevel(2, 0.5f, 0) == 2, "thermalLevel: red by status");
        check(FrameStats.thermalLevel(0, 1.05f, 0) == 2, "thermalLevel: red by headroom");
        check(FrameStats.thermalLevel(-1, Float.NaN, 1) == 1, "thermalLevel: fallback");

        // TuningBaseline: schema v1, active gameplay gating, cumulative avg, deltas, noise deadbands, save guard, pin lock, runs.jsonl, combos.json
        TuningBaseline.Record prev = new TuningBaseline.Record(98.6f, 0.92f, 7.15f, 17.1f, "0.2.2.3-tuning2", "xdriver_v5", 5979, false);
        String json = TuningBaseline.toJson(prev);
        check(json.contains("\"schema\": 1"), "schema v1 emitted");
        TuningBaseline.Record parsed = TuningBaseline.parseJson(json);
        check(parsed != null && Math.abs(parsed.avgLock - 98.6f) < 0.02f && Math.abs(parsed.avgHeadroomMs - 0.92f) < 0.02f
                && Math.abs(parsed.avgHeadroomP50Ms - 7.15f) < 0.02f
                && Math.abs(parsed.avgMargin - 17.1f) < 0.2f && "0.2.2.3-tuning2".equals(parsed.appVersion)
                && "xdriver_v5".equals(parsed.driverTag)
                && parsed.activeFrames == 5979 && !parsed.pinned, "TuningBaseline JSON round-trip");

        // Legacy JSON without avg_headroom_p50_ms / schema / app_version and with unknown keys loads safely
        TuningBaseline.Record legacy = TuningBaseline.parseJson(
                "{\"unknown_future_key\": 42, \"avg_lock\": 100.0, \"avg_headroom_ms\": -1.29, \"avg_margin\": 15.5, \"driver_tag\": \"xdriver_v5_1_ab\", \"active_frames\": 10786, \"pinned\": false}");
        check(legacy != null && Float.isNaN(legacy.avgHeadroomP50Ms) && legacy.appVersion.isEmpty()
                && Math.abs(legacy.avgHeadroomMs + 1.29f) < 0.02f, "legacy JSON fallback + unknown keys");
        TuningBaseline tbLegacy = new TuningBaseline(legacy);
        check(tbLegacy.addSample(99.8f, 1.2f, 6.8f, 25f, 60f, 1f, 800f, 70f), "legacy baseline accepts p50 sample");
        check(Float.isNaN(tbLegacy.deltaHeadroomP50Ms()) && Math.abs(tbLegacy.deltaHeadroomMs() - 2.49f) < 0.05f, "legacy p50 delta NaN, p90 delta valid");

        TuningBaseline tb = new TuningBaseline(parsed);
        check(!tb.addSample(99.5f, 3.0f, 7.0f, 25f, 60f, 1f, 20f, 5f), "menu sample ignored (draws<=40 && rp<=10)");
        check(tb.samples() == 0 && tb.activeFrames() == 0, "menu did not accumulate");
        check(tb.addSample(99.6f, 3.4f, 7.45f, 27.4f, 60f, 1f, 800f, 70f), "active 3D sample accepted");
        check(Math.abs(tb.deltaLock() - 1.0f) < 0.05f, "deltaLock +1.0");
        check(Math.abs(tb.deltaHeadroomP50Ms() - 0.30f) < 0.05f, "deltaHeadroomP50Ms +0.30");
        check(TuningBaseline.classifyDelta(0.15f, TuningBaseline.LOCK_NOISE) == TuningBaseline.DELTA_NOISE, "lock noise deadband");
        check(TuningBaseline.classifyDelta(0.25f, TuningBaseline.LOCK_NOISE) == TuningBaseline.DELTA_GAIN, "lock gain");
        check(TuningBaseline.classifyDelta(-0.25f, TuningBaseline.HEADROOM_NOISE) == TuningBaseline.DELTA_REGRESS, "headroom regress");
        check(TuningBaseline.classifyDelta(0.9f, TuningBaseline.MARGIN_NOISE) == TuningBaseline.DELTA_NOISE, "margin noise deadband");

        java.io.File tmpDir = java.nio.file.Files.createTempDirectory("tuning_baseline_dir_").toFile();
        String tid = "0100152000022000";
        try {
            java.io.File lastFile = TuningBaseline.fileFor(tmpDir, tid);
            java.io.File runsFile = TuningBaseline.runsFileFor(tmpDir, tid);
            java.io.File combosFile = TuningBaseline.combosFileFor(tmpDir, tid);
            // Seed pinned baseline
            TuningBaseline.write(lastFile, prev);

            // Throwaway run (< 600 frames) must not write anything
            check(!tb.finishRun(tmpDir, tid, "0.2.2.3-tuning3", "xdriver_v5.1", "2026-12-21T10:00:00Z"),
                    "under 600 active frames must not save");
            check(!runsFile.exists() && !combosFile.exists(), "short run created no runs/combos");

            // Reach >= 600 active frames (~12 s at 60 FPS)
            for (int i = 0; i < 11; i++) tb.addSample(99.6f, 3.4f, 7.45f, 27.4f, 60f, 1f, 800f, 70f);
            check(tb.activeFrames() >= TuningBaseline.MIN_SAVE_FRAMES, "reached >= 600 frames");

            // Pinned baseline: last_run must NOT be overwritten, but runs.jsonl + combos.json MUST still record
            tb.setPinned(true);
            check(tb.finishRun(tmpDir, tid, "0.2.2.3-tuning3", "xdriver_v5.1", "2026-12-21T10:01:00Z"),
                    "pinned run still logs runs/combos");
            TuningBaseline.Record stillPrev = TuningBaseline.load(lastFile);
            check(stillPrev != null && "xdriver_v5".equals(stillPrev.driverTag), "pinned baseline preserved");
            java.util.List<String> lines = java.nio.file.Files.readAllLines(runsFile.toPath());
            check(lines.size() == 1 && lines.get(0).contains("\"schema\":1") && lines.get(0).contains("\"0.2.2.3-tuning3\""),
                    "runs.jsonl appended once");
            // Calling finishRun again for the same run must NOT double-append
            tb.finishRun(tmpDir, tid, "0.2.2.3-tuning3", "xdriver_v5.1", "2026-12-21T10:01:05Z");
            check(java.nio.file.Files.readAllLines(runsFile.toPath()).size() == 1, "no duplicate run append on repeated stop/destroy");

            // Second run with same combo (unpinned) -> frame-weighted combo average + updates last_run
            tb.resetRun();
            tb.setPinned(false);
            for (int i = 0; i < 20; i++) tb.addSample(98.0f, 1.4f, 6.45f, 17.4f, 60f, 1f, 800f, 70f);
            check(tb.finishRun(tmpDir, tid, "0.2.2.3-tuning3", "xdriver_v5.1", "2026-12-21T10:05:00Z"),
                    "second run saved");
            TuningBaseline.Record updatedLast = TuningBaseline.load(lastFile);
            check(updatedLast != null && "0.2.2.3-tuning3".equals(updatedLast.appVersion)
                    && "xdriver_v5.1".equals(updatedLast.driverTag), "unpinned baseline updated");
            check(java.nio.file.Files.readAllLines(runsFile.toPath()).size() == 2, "runs.jsonl has 2 lines");
            java.util.Map<String, TuningBaseline.ComboStats> combos = TuningBaseline.loadCombos(combosFile);
            TuningBaseline.ComboStats cs = combos.get("0.2.2.3-tuning3|xdriver_v5.1");
            check(cs != null && cs.runs == 2 && cs.activeFrames == 720 + 1200 && "2026-12-21T10:05:00Z".equals(cs.lastTs),
                    "combo runs & total frames");
            float expectedLock = (99.6f * 720f + 98.0f * 1200f) / 1920f;
            float expectedP50 = (7.45f * 720f + 6.45f * 1200f) / 1920f;
            check(Math.abs(cs.avgLock - expectedLock) < 0.05f && Math.abs(cs.avgHeadroomP50Ms - expectedP50) < 0.05f,
                    "combo frame-weighted averages");

            tb.resetRun();
            check(tb.samples() == 0 && tb.activeFrames() == 0 && tb.hasPrevious(), "resetRun zeroes current only");

            // TuningStore routing, fallback on revoked/failing primary (simulated SAF), copyMissing, and corrupt JSON guard
            java.io.File primaryDir = java.nio.file.Files.createTempDirectory("tuning_saf_primary_").toFile();
            java.io.File fallbackDir = java.nio.file.Files.createTempDirectory("tuning_saf_fallback_").toFile();
            try {
                TuningStore.Local primary = new TuningStore.Local(primaryDir, "SharedBench");
                TuningStore.Local fallback = new TuningStore.Local(fallbackDir, "Local (default)");
                TuningStore.Fallback routed = new TuningStore.Fallback(primary, fallback);
                check("SharedBench".equals(routed.label()) && !routed.fellBack(), "primary label active");

                // Healthy primary routes writes to primary, not fallback
                TuningBaseline tbSaf = new TuningBaseline(null);
                for (int i = 0; i < 12; i++) tbSaf.addSample(99.5f, 2.2f, 7.1f, 24.0f, 60f, 1f, 800f, 70f);
                check(tbSaf.finishRun(routed, tid, "0.2.2.3-tuning4", "xdriver_v5.1", "2026-12-21T11:00:00Z"), "routed finishRun");
                check(primary.exists(TuningBaseline.lastRunName(tid)) && !fallback.exists(TuningBaseline.lastRunName(tid)),
                        "healthy primary receives writes");
                check(primary.exists(TuningBaseline.runsName(tid)) && primary.exists(TuningBaseline.combosName(tid)),
                        "healthy primary receives runs & combos");

                // copyMissing copies missing files without clobbering existing ones in target
                fallback.writeText(TuningBaseline.lastRunName(tid), TuningBaseline.toJson(prev));
                int copied = TuningStore.copyMissing(primary, fallback, TuningBaseline.allNamesFor(tid));
                check(copied == 2, "copied only missing runs.jsonl and combos.json, got " + copied);
                TuningBaseline.Record kept = TuningBaseline.load(fallback, tid);
                check(kept != null && "xdriver_v5".equals(kept.driverTag), "existing target last_run not clobbered");

                // Revoked/throwing primary store gracefully falls back to local without crashing
                TuningStore revoked = new TuningStore() {
                    @Override public String readText(String name, int maxBytes) { throw new SecurityException("revoked"); }
                    @Override public boolean writeText(String name, String content) { throw new SecurityException("revoked"); }
                    @Override public boolean exists(String name) { throw new SecurityException("revoked"); }
                    @Override public String label() { return "RevokedSAF"; }
                };
                TuningStore.Fallback degraded = new TuningStore.Fallback(revoked, fallback);
                TuningBaseline.Record fromFallback = TuningBaseline.load(degraded, tid);
                check(degraded.fellBack() && "Local (default)".equals(degraded.label()), "fell back to local label");
                check(fromFallback != null && "xdriver_v5".equals(fromFallback.driverTag), "read fell back cleanly");

                TuningBaseline tbFallback = new TuningBaseline(fromFallback);
                for (int i = 0; i < 12; i++) tbFallback.addSample(99.1f, 1.5f, 6.9f, 21.0f, 60f, 1f, 800f, 70f);
                check(tbFallback.finishRun(degraded, tid, "0.2.2.3-tuning4", "xdriver_v5.1", "2026-12-21T11:05:00Z"),
                        "write fell back cleanly on revoked SAF");
                TuningBaseline.Record afterFallback = TuningBaseline.load(fallback, tid);
                check(afterFallback != null && "xdriver_v5.1".equals(afterFallback.driverTag), "fallback received updated baseline");

                // Corrupt/partial JSON returns null safely without throwing
                check(TuningBaseline.parseJson("{ \"schema\": 1, \"avg_lock\": ") == null, "corrupt last_run ignored safely");
                check(TuningBaseline.parseCombosJson("{ \"schema\": 1, \"combos\": { \"broken\": ").isEmpty(), "corrupt combos ignored safely");

                // SessionSnapshot, active-gameplay-only extras, Markdown summary, and HistoryMetric ranking
                TuningBaseline tbSnap = new TuningBaseline(prev);
                check(!tbSnap.addSample(50f, -5f, 0f, 1f, 30f, 1f, 10f, 2f), "pause/menu sample excluded from snapshot");
                check(tbSnap.addSample(99.6f, 2.4f, 7.45f, 27.0f, 60f, 1f, 900f, 70f), "active sample 1");
                tbSnap.addSessionExtras(9.2f, 14.3f, 55f, 5.2f, 64, 28.4f);
                check(tbSnap.addSample(99.4f, 2.0f, 7.05f, 25.0f, 59f, 1f, 850f, 68f), "active sample 2");
                tbSnap.addSessionExtras(9.6f, 14.7f, 53f, 5.0f, 68, 29.6f);
                tbSnap.setPinned(true);
                TuningBaseline.SessionSnapshot snap = tbSnap.snapshot("0.2.2.5-tuning1", "xdriver_v5.1", true);
                check(snap.samples == 2 && snap.maxTempC == 68 && Math.abs(snap.avgPowerW - 5.1f) < 0.05f
                        && Math.abs(snap.avgLatencyMs - 29.0f) < 0.05f && snap.pinned, "SessionSnapshot aggregates");
                String md = TuningBaseline.formatSummaryMarkdown(snap);
                check(md.contains("0.2.2.5-tuning1 · xdriver_v5.1") && md.contains("LOCK: 99.5%")
                        && md.contains("Lat 29.0 ms") && md.contains("[Pinned]"), "Markdown summary with latency & pin");
                TuningBaseline.SessionSnapshot snapNoLat = tbSnap.snapshot("0.2.2.5-tuning1", "xdriver_v5.1", false);
                check(!TuningBaseline.formatSummaryMarkdown(snapNoLat).contains("Lat "), "Latency hidden when toggle off");
                check("1m 15s".equals(TuningBaseline.formatDuration(75f)) && "42s".equals(TuningBaseline.formatDuration(42f)), "formatDuration");

                java.util.Map<String, TuningBaseline.ComboStats> rankMap = new java.util.LinkedHashMap<>();
                rankMap.put("a|d1", new TuningBaseline.ComboStats("a", "d1", 2, 3000, 96.0f, Float.NaN, -1.5f, 14.0f, "2026-12-21T10:00:00Z"));
                rankMap.put("b|d2", new TuningBaseline.ComboStats("b", "d2", 3, 5000, 99.5f, 7.2f, 2.4f, 27.0f, "2026-12-21T11:00:00Z"));
                rankMap.put("c|d3", new TuningBaseline.ComboStats("c", "d3", 1, 2000, 98.0f, 6.5f, 0.5f, 20.0f, "2026-12-21T12:00:00Z"));
                java.util.List<TuningBaseline.ComboStats> byHr90 = TuningBaseline.rankCombos(rankMap, TuningBaseline.HistoryMetric.HR_P90);
                check("d2".equals(byHr90.get(0).driverTag) && "d3".equals(byHr90.get(1).driverTag) && "d1".equals(byHr90.get(2).driverTag),
                        "rankCombos HR_P90 descending");
                java.util.List<TuningBaseline.ComboStats> byHr50 = TuningBaseline.rankCombos(rankMap, TuningBaseline.HistoryMetric.HR_P50);
                check("d2".equals(byHr50.get(0).driverTag) && "d1".equals(byHr50.get(2).driverTag),
                        "rankCombos HR_P50 places NaN last");

                // Overall scoring formula (Lock 0..60 zoomed 70..100%, HR 0..40 zoomed -2..+4ms)
                check(Math.abs(TuningBaseline.lockScore(70f) - 0f) < 0.01f && Math.abs(TuningBaseline.lockScore(85f) - 30f) < 0.01f
                        && Math.abs(TuningBaseline.lockScore(100f) - 60f) < 0.01f && Math.abs(TuningBaseline.lockScore(50f) - 0f) < 0.01f,
                        "lockScore 70..100 -> 0..60");
                check(Math.abs(TuningBaseline.hrScore(-2f) - 0f) < 0.01f && Math.abs(TuningBaseline.hrScore(0f) - 13.333f) < 0.05f
                        && Math.abs(TuningBaseline.hrScore(4f) - 40f) < 0.01f && Math.abs(TuningBaseline.hrScore(8f) - 40f) < 0.01f,
                        "hrScore -2..+4 -> 0..40");
                check(Math.abs(TuningBaseline.overallScore(100f, 4f) - 100f) < 0.01f, "overallScore max 100");

                // Recency slice + chronological ordering + Top-3 indices
                java.util.List<TuningBaseline.ComboStats> recent2 = TuningBaseline.sliceRecentCombos(rankMap, 2, true, TuningBaseline.HistoryMetric.OVERALL);
                check(recent2.size() == 2 && "d2".equals(recent2.get(0).driverTag) && "d3".equals(recent2.get(1).driverTag),
                        "sliceRecentCombos last 2 chronological oldest->newest");
                int[] top2 = TuningBaseline.topIndices(recent2, TuningBaseline.HistoryMetric.OVERALL, 2);
                check(top2.length == 2 && top2[0] == 0 && top2[1] == 1, "topIndices ranks d2 above d3");

                // Per-run outlier pruning (deleteRunAndRebuild) + undo (restoreRunAndRebuild)
                TuningBaseline.RunEntry r1 = new TuningBaseline.RunEntry("2026-12-21T10:00:00Z", "v1", "drvA", 1000, 99.0f, 7.0f, 2.0f, 25f);
                TuningBaseline.RunEntry r2 = new TuningBaseline.RunEntry("2026-12-21T10:05:00Z", "v1", "drvA", 1000, 75.0f, 3.0f, -1.5f, 5f);
                TuningBaseline.appendRunLine(primary, TuningBaseline.runsName("prune_test"), r1);
                TuningBaseline.appendRunLine(primary, TuningBaseline.runsName("prune_test"), r2);
                TuningBaseline.updateCombos(primary, TuningBaseline.combosName("prune_test"), r1);
                TuningBaseline.updateCombos(primary, TuningBaseline.combosName("prune_test"), r2);
                check(TuningBaseline.loadRuns(primary, "prune_test").size() == 2, "2 runs before prune");
                TuningBaseline.RunEntry deleted = TuningBaseline.deleteRunAndRebuild(primary, "prune_test", 1);
                check(deleted != null && Math.abs(deleted.avgLock - 75.0f) < 0.05f, "pruned outlier run");
                java.util.Map<String, TuningBaseline.ComboStats> afterPrune = TuningBaseline.loadCombos(primary, TuningBaseline.combosName("prune_test"));
                TuningBaseline.ComboStats prunedCombo = afterPrune.get("v1|drvA");
                check(prunedCombo != null && prunedCombo.runs == 1 && Math.abs(prunedCombo.avgLock - 99.0f) < 0.05f,
                        "combo recomputed cleanly after outlier prune");
                check(TuningBaseline.restoreRunAndRebuild(primary, "prune_test", deleted, 1), "undo restore succeeded");
                check(TuningBaseline.loadRuns(primary, "prune_test").size() == 2
                        && TuningBaseline.loadCombos(primary, TuningBaseline.combosName("prune_test")).get("v1|drvA").runs == 2,
                        "undo restored both runs.jsonl and combos.json");
            } finally {
                for (java.io.File f2 : primaryDir.listFiles()) f2.delete();
                primaryDir.delete();
                for (java.io.File f2 : fallbackDir.listFiles()) f2.delete();
                fallbackDir.delete();
            }
        } finally {
            for (java.io.File f2 : tmpDir.listFiles()) f2.delete();
            tmpDir.delete();
        }
        System.out.println("ok");
    }
}
