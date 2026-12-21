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

        // TuningBaseline: active gameplay gating, cumulative avg, deltas, noise deadbands, save guard, pin lock
        TuningBaseline.Record prev = new TuningBaseline.Record(98.6f, 0.92f, 7.15f, 17.1f, "xdriver_v5", 5979, false);
        String json = TuningBaseline.toJson(prev);
        TuningBaseline.Record parsed = TuningBaseline.parseJson(json);
        check(parsed != null && Math.abs(parsed.avgLock - 98.6f) < 0.02f && Math.abs(parsed.avgHeadroomMs - 0.92f) < 0.02f
                && Math.abs(parsed.avgHeadroomP50Ms - 7.15f) < 0.02f
                && Math.abs(parsed.avgMargin - 17.1f) < 0.2f && "xdriver_v5".equals(parsed.driverTag)
                && parsed.activeFrames == 5979 && !parsed.pinned, "TuningBaseline JSON round-trip");

        // Legacy JSON without avg_headroom_p50_ms loads safely with NaN p50
        TuningBaseline.Record legacy = TuningBaseline.parseJson(
                "{\"avg_lock\": 100.0, \"avg_headroom_ms\": -1.29, \"avg_margin\": 15.5, \"driver_tag\": \"xdriver_v5_1_ab\", \"active_frames\": 10786, \"pinned\": false}");
        check(legacy != null && Float.isNaN(legacy.avgHeadroomP50Ms) && Math.abs(legacy.avgHeadroomMs + 1.29f) < 0.02f, "legacy JSON fallback");
        TuningBaseline tbLegacy = new TuningBaseline(legacy);
        check(tbLegacy.addSample(99.8f, 1.2f, 6.8f, 60f, 1f, 800f, 70f), "legacy baseline accepts p50 sample");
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
        java.io.File tmp = java.io.File.createTempFile("tuning_baseline_test_", ".json");
        try {
            check(!tb.saveIfEligible(tmp, "xdriver_v5.1"), "under 1800 active frames must not save");
            for (int i = 0; i < 35; i++) tb.addSample(99.6f, 3.4f, 27.4f, 60f, 1f, 800f, 70f);
            check(tb.activeFrames() >= TuningBaseline.MIN_SAVE_FRAMES, "reached >= 1800 frames");
            tb.setPinned(true);
            check(!tb.saveIfEligible(tmp, "xdriver_v5.1"), "pinned baseline must not overwrite");
            tb.setPinned(false);
            check(tb.saveIfEligible(tmp, "xdriver_v5.1"), "eligible unpinned run saves");
            TuningBaseline.Record saved = TuningBaseline.load(tmp);
            check(saved != null && "xdriver_v5.1".equals(saved.driverTag) && saved.activeFrames >= 1800, "saved baseline reload");
            tb.resetRun();
            check(tb.samples() == 0 && tb.activeFrames() == 0 && tb.hasPrevious(), "resetRun zeroes current only");
        } finally {
            tmp.delete();
        }
        System.out.println("ok");
    }
}
