package dev.peanuts.overlay;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;

import dev.peanuts.Bridge;

import java.io.File;
import java.util.Locale;

/**
 * Redesigned compact Tuning HUD overlay:
 * - Two ultra-slim top-edge pills symmetrically flanking the top-center oval menu button,
 *   staying clear of L3 (left) and R3/ZR/R (right).
 * - Tapping either pill toggles an expandable detailed tuning drawer with Reset Run & Pin Baseline.
 * - Runs on the UI thread at ~1 Hz with pre-allocated buffers (zero per-frame render-thread allocations).
 */
public final class TuningHud {
    private static final int BG_PILL = 0xE60E1116;      // #0E1116 @ 90% opacity
    private static final int BG_DRAWER = 0xEB0E1116;    // #0E1116 @ 92% opacity
    private static final int BG_BTN = 0xFF1A1F29;
    private static final int BG_BTN_PIN = 0xFF3A2A0A;
    private static final int BORDER = 0x1FFFFFFF;       // #FFFFFF1F subtle 1px border
    private static final int BORDER_PIN = 0x80F59E0B;

    private static final int COL_LABEL = 0xFF9CA3AF;    // muted gray labels
    private static final int COL_VALUE = 0xFFF3F4F6;    // crisp near-white neutral values
    private static final int COL_DIM = 0xFF6B7280;      // within-noise deltas & dim footer
    private static final int COL_GREEN = 0xFF4CAF50;    // locked / healthy / gain
    private static final int COL_AMBER = 0xFFF59E0B;    // thin margin / warning
    private static final int COL_RED = 0xFFF44336;      // drops / throttling / regression

    /** Width of the transparent center spacer flanking the top-center oval menu button. */
    private static final int MENU_GAP_DP = 72;

    private final Context ctx;
    private final String titleId;
    private final String buildTag;
    private TuningStore store;
    private final TuningBaseline baseline;

    private final LinearLayout container;
    private final TextView leftPill;
    private final TextView rightPill;
    private final LinearLayout drawer;
    private final TextView detailText;
    private final TextView folderText;
    private final TextView resetFolderBtn;
    private final TextView footerText;
    private final TextView resetBtn;
    private final TextView pinBtn;

    private final float[] paceBuf = new float[16];
    private final SpannableStringBuilder leftSb = new SpannableStringBuilder();
    private final SpannableStringBuilder rightSb = new SpannableStringBuilder();
    private final SpannableStringBuilder detailSb = new SpannableStringBuilder();

    private boolean expanded;
    private boolean showing;
    private long lastTickMs;
    private long lastAutoSaveMs;
    private boolean lastActiveGame;

    public TuningHud(Context c, FrameLayout root, View insertBelow, String titleId, String buildTag) {
        this.ctx = c;
        this.titleId = titleId != null ? titleId : "";
        this.buildTag = buildTag != null ? buildTag : "";
        this.store = SafTuningStore.openStore(c);
        TuningBaseline.Record loaded = TuningBaseline.load(store, this.titleId);
        if (loaded == null) {
            File fallback = c.getExternalFilesDir(null);
            if (fallback != null) {
                loaded = TuningBaseline.load(TuningBaseline.fileFor(fallback, this.titleId));
            }
        }
        this.baseline = new TuningBaseline(loaded);

        float dp = c.getResources().getDisplayMetrics().density;
        int padH = Math.round(6 * dp);
        int padV = Math.round(3 * dp);

        container = new LinearLayout(c);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setGravity(Gravity.CENTER_HORIZONTAL);
        container.setVisibility(View.GONE);

        // Top 2-pill strip flanking the top-center oval menu button
        LinearLayout strip = new LinearLayout(c);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setGravity(Gravity.CENTER_VERTICAL);

        leftPill = makePill(c, dp, padH, padV);
        rightPill = makePill(c, dp, padH, padV);
        leftPill.setOnClickListener(v -> toggleDrawer());
        rightPill.setOnClickListener(v -> toggleDrawer());

        Space centerGap = new Space(c);
        strip.addView(leftPill, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        strip.addView(centerGap, new LinearLayout.LayoutParams(Math.round(MENU_GAP_DP * dp), 1));
        strip.addView(rightPill, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        container.addView(strip, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Expandable tuning drawer below the strip
        drawer = new LinearLayout(c);
        drawer.setOrientation(LinearLayout.VERTICAL);
        drawer.setBackground(makeCardBg(BG_DRAWER, BORDER, 10 * dp));
        int dPadH = Math.round(10 * dp), dPadV = Math.round(7 * dp);
        drawer.setPadding(dPadH, dPadV, dPadH, dPadV);
        drawer.setVisibility(View.GONE);

        detailText = new TextView(c);
        detailText.setTypeface(Typeface.MONOSPACE);
        detailText.setFontFeatureSettings("tnum");
        detailText.setTextSize(10.5f);
        detailText.setLineSpacing(Math.round(2 * dp), 1f);
        detailText.setTextColor(COL_VALUE);
        drawer.addView(detailText, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Action row: Reset Run + Pin Baseline
        LinearLayout actions = new LinearLayout(c);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.START);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        actLp.topMargin = Math.round(6 * dp);

        resetBtn = makeActionBtn(c, dp, "Reset Run");
        resetBtn.setOnClickListener(v -> {
            baseline.resetRun();
            lastTickMs = 0L;
        });

        pinBtn = makeActionBtn(c, dp, "Pin Baseline");
        pinBtn.setOnClickListener(v -> {
            baseline.setPinned(!baseline.isPinned());
            baseline.savePinState(store, this.titleId);
            syncPinButton(dp);
        });
        syncPinButton(dp);

        actions.addView(resetBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams pinLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pinLp.leftMargin = Math.round(6 * dp);
        actions.addView(pinBtn, pinLp);
        TextView historyBtn = makeActionBtn(c, dp, "History");
        historyBtn.setOnClickListener(v -> openHistory());
        LinearLayout.LayoutParams histLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        histLp.leftMargin = Math.round(6 * dp);
        actions.addView(historyBtn, histLp);
        drawer.addView(actions, actLp);

        // Shared Tuning Folder row: pick SAF folder or reset to local
        LinearLayout folderRow = new LinearLayout(c);
        folderRow.setOrientation(LinearLayout.HORIZONTAL);
        folderRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams fldLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fldLp.topMargin = Math.round(5 * dp);

        folderText = makeActionBtn(c, dp, "Folder: " + SafTuningStore.savedLabel(c));
        folderText.setOnClickListener(v -> {
            if (ctx instanceof Activity) SafTuningStore.launchPicker((Activity) ctx);
        });
        folderRow.addView(folderText, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        resetFolderBtn = makeActionBtn(c, dp, "Reset to local");
        resetFolderBtn.setOnClickListener(v -> {
            SafTuningStore.clearTreeUri(ctx);
            reloadStore();
        });
        LinearLayout.LayoutParams rfLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rfLp.leftMargin = Math.round(6 * dp);
        folderRow.addView(resetFolderBtn, rfLp);
        drawer.addView(folderRow, fldLp);
        syncFolderRow();

        // Dim footer: buildTag · driver_tag (vs prev_driver_tag)
        footerText = new TextView(c);
        footerText.setTypeface(Typeface.MONOSPACE);
        footerText.setFontFeatureSettings("tnum");
        footerText.setTextSize(9.5f);
        footerText.setTextColor(COL_DIM);
        LinearLayout.LayoutParams footLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        footLp.topMargin = Math.round(5 * dp);
        drawer.addView(footerText, footLp);

        LinearLayout.LayoutParams drawerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        drawerLp.topMargin = Math.round(4 * dp);
        container.addView(drawer, drawerLp);

        FrameLayout.LayoutParams rootLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        rootLp.topMargin = Math.round(4 * dp);
        int idx = insertBelow != null ? root.indexOfChild(insertBelow) : -1;
        if (idx >= 0) root.addView(container, idx, rootLp);
        else root.addView(container, rootLp);
    }

    private static TextView makePill(Context c, float dp, int padH, int padV) {
        TextView tv = new TextView(c);
        tv.setSingleLine(true);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setFontFeatureSettings("tnum");
        tv.setTextSize(9.5f);
        tv.setTextColor(COL_VALUE);
        tv.setPadding(padH, padV, padH, padV);
        tv.setBackground(makeCardBg(BG_PILL, BORDER, 12 * dp));
        tv.setClickable(true);
        return tv;
    }

    private static TextView makeActionBtn(Context c, float dp, String label) {
        TextView tv = new TextView(c);
        tv.setSingleLine(true);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(9.5f);
        tv.setTextColor(COL_VALUE);
        tv.setText(label);
        tv.setPadding(Math.round(8 * dp), Math.round(3 * dp), Math.round(8 * dp), Math.round(3 * dp));
        tv.setBackground(makeCardBg(BG_BTN, BORDER, 6 * dp));
        tv.setClickable(true);
        return tv;
    }

    private static GradientDrawable makeCardBg(int fill, int stroke, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        d.setStroke(1, stroke);
        return d;
    }

    private void syncPinButton(float dp) {
        boolean pin = baseline.isPinned();
        pinBtn.setText(pin ? "Baseline Pinned" : "Pin Baseline");
        pinBtn.setTextColor(pin ? COL_AMBER : COL_VALUE);
        pinBtn.setBackground(makeCardBg(pin ? BG_BTN_PIN : BG_BTN, pin ? BORDER_PIN : BORDER, 6 * dp));
    }

    private void toggleDrawer() {
        expanded = !expanded;
        drawer.setVisibility(expanded ? View.VISIBLE : View.GONE);
    }

    public void setVisible(boolean visible) {
        if (showing == visible) return;
        showing = visible;
        container.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (!visible) lastTickMs = 0L;
    }

    /** Called from GameActivity.fpsTick (~500 ms); internally rate-limited to ~1 Hz. */
    public void tick(boolean active) {
        setVisible(active);
        if (!active) return;

        long now = SystemClock.elapsedRealtime();
        if (lastTickMs != 0L && now - lastTickMs < 950L) return;
        float dtSec = lastTickMs != 0L ? (now - lastTickMs) / 1000f : 1.0f;
        lastTickMs = now;

        int m = Bridge.paceStatsSafe(paceBuf);
        if (m < 15) {
            leftSb.clear();
            put(leftSb, "LOCK ", COL_LABEL);
            put(leftSb, "--", COL_DIM);
            put(leftSb, " · ", COL_DIM);
            put(leftSb, "-- FPS", COL_DIM);
            leftPill.setText(leftSb);

            rightSb.clear();
            put(rightSb, "HR ", COL_LABEL);
            put(rightSb, "p50 --", COL_DIM);
            put(rightSb, " / ", COL_DIM);
            put(rightSb, "p90 --", COL_DIM);
            put(rightSb, " · ", COL_DIM);
            put(rightSb, "M--", COL_DIM);
            rightPill.setText(rightSb);
            if (expanded) updateFooter();
            return;
        }

        float fps = paceBuf[0];
        float lockPct = paceBuf[1];
        float gpuP50 = paceBuf[3];
        float gpuP90 = paceBuf[4];
        float e2eP90 = paceBuf[5];
        float recMs = paceBuf[6];
        float cpuMs = paceBuf[7];
        float flrPct = paceBuf[8];
        float thermalHr = paceBuf[9];
        int thStatus = Math.round(paceBuf[10]);
        float drawsPf = paceBuf[11];
        float rpPf = paceBuf[12];
        float barBreaksPf = paceBuf[13];
        float targetMs = paceBuf[14] > 0f ? paceBuf[14] : 16.667f;

        float headroomP50Ms = gpuP50 >= 0f ? (targetMs - gpuP50) : Float.NaN;
        float headroomMs = gpuP90 >= 0f ? (targetMs - gpuP90) : Float.NaN;
        float margin = FrameStats.gpuMargin(gpuP50, gpuP90, targetMs);
        lastActiveGame = baseline.addSample(lockPct, headroomMs, headroomP50Ms, margin, fps, dtSec, drawsPf, rpPf);
        if (lastActiveGame) {
            int tempC = SocTemp.celsius();
            float latMs = Hud.latencyEnabled() ? Bridge.latencyMsSafe() : Float.NaN;
            baseline.addSessionExtras(gpuP50, gpuP90, Hud.lastLow1Fps(), Hud.lastPowerW(),
                    tempC != SocZones.NONE ? tempC : Integer.MIN_VALUE, latMs);
        }

        // Periodic background checkpoint for last_run_<titleid>.json so force-stop preserves baseline
        if (lastActiveGame && !baseline.isPinned() && baseline.activeFrames() >= TuningBaseline.MIN_SAVE_FRAMES
                && now - lastAutoSaveMs >= 30_000L) {
            lastAutoSaveMs = now;
            String drv = Hud.driverName();
            baseline.checkpointBaseline(store, titleId, buildTag, drv != null ? drv : "System");
        }

        boolean showDeltas = baseline.hasPrevious() && baseline.samples() > 0;

        // Left pill: LOCK <lock>% (<Δlock>) · <fps> FPS
        leftSb.clear();
        put(leftSb, "LOCK ", COL_LABEL);
        put(leftSb, fmt("%.1f%%", lockPct), lockPct >= 99f ? COL_GREEN : lockPct >= 95f ? COL_AMBER : COL_RED);
        if (showDeltas) {
            float dLock = baseline.deltaLock();
            put(leftSb, fmt(" (%+.1f)", dLock), deltaColor(dLock, TuningBaseline.LOCK_NOISE));
        }
        put(leftSb, " · ", COL_DIM);
        put(leftSb, fmt("%.1f", fps), COL_VALUE);
        put(leftSb, " FPS", COL_LABEL);
        leftPill.setText(leftSb);

        // Right pill: HR p50 <+hr50> / p90 <+hr90> (<Δhr90>) · M<margin> (<Δm>)
        rightSb.clear();
        put(rightSb, "HR ", COL_LABEL);
        put(rightSb, "p50 ", COL_LABEL);
        if (!Float.isNaN(headroomP50Ms)) {
            int hr50Col = headroomP50Ms >= 2.0f ? COL_GREEN : headroomP50Ms >= 0f ? COL_AMBER : COL_RED;
            put(rightSb, fmt("%+.1f", headroomP50Ms), hr50Col);
        } else {
            put(rightSb, "--", COL_DIM);
        }
        put(rightSb, " / ", COL_DIM);
        put(rightSb, "p90 ", COL_LABEL);
        if (!Float.isNaN(headroomMs)) {
            int hrCol = headroomMs >= 2.0f ? COL_GREEN : headroomMs >= 0f ? COL_AMBER : COL_RED;
            put(rightSb, fmt("%+.1f", headroomMs), hrCol);
            if (showDeltas) {
                float dHr = baseline.deltaHeadroomMs();
                put(rightSb, fmt(" (%+.1f)", dHr), deltaColor(dHr, TuningBaseline.HEADROOM_NOISE));
            }
        } else {
            put(rightSb, "--", COL_DIM);
        }
        put(rightSb, " · ", COL_DIM);
        put(rightSb, "M", COL_LABEL);
        if (!Float.isNaN(margin)) {
            int mCol = margin >= 25f ? COL_GREEN : margin >= 10f ? COL_AMBER : COL_RED;
            put(rightSb, fmt("%.0f", margin), mCol);
            if (showDeltas) {
                float dM = baseline.deltaMargin();
                put(rightSb, fmt(" (%+.0f)", dM), deltaColor(dM, TuningBaseline.MARGIN_NOISE));
            }
        } else {
            put(rightSb, "--", COL_DIM);
        }
        rightPill.setText(rightSb);

        if (expanded) {
            detailSb.clear();
            putRow(detailSb, "GPU     ",
                    gpuP50 >= 0f && gpuP90 >= 0f ? fmt("%.1f / %.1f ms", gpuP50, gpuP90) : "--",
                    Float.isNaN(margin) ? COL_DIM : margin >= 25f ? COL_GREEN : margin >= 10f ? COL_AMBER : COL_RED);
            putRow(detailSb, "E2E     ",
                    e2eP90 >= 0f ? fmt("%.1f ms", e2eP90) : "--",
                    e2eP90 < 0f ? COL_DIM : e2eP90 <= targetMs ? COL_GREEN : e2eP90 <= targetMs * 1.25f ? COL_AMBER : COL_RED);
            putRow(detailSb, "Rec     ",
                    fmt("%.1f ms (CPU %.1f)", recMs, cpuMs),
                    COL_VALUE);
            putRow(detailSb, "Floor   ",
                    flrPct >= 0f ? fmt("%.0f%%", flrPct) : "--",
                    flrPct < 0f ? COL_DIM : flrPct <= 25f ? COL_GREEN : flrPct <= 60f ? COL_AMBER : COL_RED);
            int thLv = FrameStats.thermalLevel(thStatus, thermalHr, 0);
            String thVal = !Float.isNaN(thermalHr)
                    ? fmt("hr %.2f (s%d)", thermalHr, Math.max(0, thStatus))
                    : (thStatus >= 0 ? "s" + thStatus : "--");
            putRow(detailSb, "Throttle", thVal, thLv == 2 ? COL_RED : thLv == 1 ? COL_AMBER : COL_GREEN);
            putRow(detailSb, "Draws   ",
                    fmt("%.0f · RP %.0f · brk %.1f", drawsPf, rpPf, barBreaksPf),
                    COL_VALUE);

            String runVal;
            if (baseline.samples() > 0) {
                float avgP50 = baseline.curAvgHeadroomP50Ms();
                String hrStr = Float.isNaN(avgP50)
                        ? fmt("p90 %+.1fms", baseline.curAvgHeadroomMs())
                        : fmt("p50 %+.1f / p90 %+.1fms", avgP50, baseline.curAvgHeadroomMs());
                runVal = fmt("avg %.1f%% · %s · M%.0f (%df)%s",
                        baseline.curAvgLock(), hrStr, baseline.curAvgMargin(),
                        baseline.activeFrames(), lastActiveGame ? "" : " [menu]");
            } else {
                runVal = "waiting for 3D gameplay…";
            }
            put(detailSb, "Run     ", COL_LABEL);
            put(detailSb, runVal, lastActiveGame ? COL_VALUE : COL_DIM);

            detailText.setText(detailSb);
            updateFooter();
        }
    }

    /** Reload the active TuningStore after the user picks or resets the Shared Tuning Folder. */
    public void reloadStore() {
        this.store = SafTuningStore.openStore(ctx);
        syncFolderRow();
        updateFooter();
    }

    /** Snapshot active gameplay session metrics for the Pause Summary Card (zero idle dilution). */
    public TuningBaseline.SessionSnapshot snapshotSession() {
        String drv = Hud.driverName();
        return baseline.snapshot(buildTag, drv != null ? drv : "System", Hud.latencyEnabled());
    }

    /** Toggle Pin Baseline from either the Tuning drawer or the Pause Summary Card. */
    public void togglePinBaseline() {
        baseline.setPinned(!baseline.isPinned());
        baseline.savePinState(store, this.titleId);
        syncPinButton(ctx.getResources().getDisplayMetrics().density);
    }

    /** Open the Canvas Combo Comparison History dialog for the current title. */
    public void openHistory() {
        String drv = Hud.driverName();
        String activeKey = TuningBaseline.comboKey(buildTag, drv != null ? drv : "System");
        TuningBaseline.Record prev = baseline.previous();
        String pinnedKey = (prev != null && baseline.isPinned())
                ? TuningBaseline.comboKey(prev.appVersion, prev.driverTag) : "";
        TuningHistoryDialog.show(ctx, store, titleId, activeKey, pinnedKey);
    }

    private void syncFolderRow() {
        boolean hasSaf = SafTuningStore.savedTreeUri(ctx) != null;
        folderText.setText("Folder: " + store.label());
        resetFolderBtn.setVisibility(hasSaf ? View.VISIBLE : View.GONE);
    }

    public void saveBaseline() {
        String drv = Hud.driverName();
        baseline.finishRun(store, titleId, buildTag, drv != null ? drv : "System", TuningBaseline.utcNowIso());
    }

    private void updateFooter() {
        String drv = Hud.driverName();
        String curTag = formatTag(buildTag, drv != null ? drv : "System");
        TuningBaseline.Record prev = baseline.previous();
        if (prev != null) {
            String prevTag = formatTag(prev.appVersion, prev.driverTag);
            if (!prevTag.isEmpty()) {
                footerText.setText(curTag + "  vs " + prevTag);
                return;
            }
        }
        footerText.setText(curTag);
    }

    private static String formatTag(String appVer, String drv) {
        boolean hasApp = appVer != null && !appVer.isEmpty();
        boolean hasDrv = drv != null && !drv.isEmpty();
        if (hasApp && hasDrv) return appVer + " · " + drv;
        return hasApp ? appVer : (hasDrv ? drv : "");
    }

    private static int deltaColor(float delta, float noise) {
        int cls = TuningBaseline.classifyDelta(delta, noise);
        return cls == TuningBaseline.DELTA_GAIN ? COL_GREEN
                : cls == TuningBaseline.DELTA_REGRESS ? COL_RED : COL_DIM;
    }

    private static void putRow(SpannableStringBuilder sb, String label, String val, int valColor) {
        put(sb, label, COL_LABEL);
        put(sb, val, valColor);
        sb.append('\n');
    }

    private static void put(SpannableStringBuilder sb, String text, int color) {
        int a = sb.length();
        sb.append(text);
        sb.setSpan(new ForegroundColorSpan(color), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static String fmt(String f, Object... a) {
        return String.format(Locale.ROOT, f, a);
    }
}
