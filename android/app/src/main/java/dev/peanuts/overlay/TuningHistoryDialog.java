package dev.peanuts.overlay;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * OLED Telemetry Dashboard modal for Tuning History:
 * - Obsidian surface (#0D111A) with 1dp border (#1E293B) and cyan->violet top specular rim.
 * - Gradient header accent bar, <shown>/<total> COMBOS badge, recessed metric tab bar
 *   (Overall, p90 HR, p50 HR, LOCK %, Margin), persisted recency filter (5/10/25/100/All),
 *   adaptive Canvas chart, Tap-to-Inspect card with mini gauges, and per-run outlier pruning (×) + Undo.
 */
public final class TuningHistoryDialog {
    private static final String PREF_LIMIT = "pn_tuning_history_limit";
    private static final int[] RECENCY_OPTS = {5, 10, 25, 100, 0};   // 0 = All

    private static final int COL_SURFACE = 0xFF0D111A;
    private static final int COL_BORDER = 0xFF1E293B;
    private static final int COL_TRACK = 0xFF080B12;
    private static final int COL_TRACK_BORDER = 0xFF1A2233;
    private static final int COL_CARD = 0xFF111623;
    private static final int COL_CARD_BORDER = 0xFF26334D;
    private static final int COL_TEXT = 0xFFF3F4F6;
    private static final int COL_SUB = 0xFF94A3B8;
    private static final int COL_DIM = 0xFF64748B;
    private static final int COL_CYAN = 0xFF06B6D4;
    private static final int COL_MINT = 0xFF34D399;
    private static final int COL_VIOLET = 0xFF8B5CF6;
    private static final int COL_BLUE = 0xFF1D4ED8;
    private static final int COL_SKY = 0xFF0EA5E9;
    private static final int COL_DEL_BG = 0xFF2D121A;
    private static final int COL_DEL_BORDER = 0xFFE11D48;
    private static final int COL_DEL_ICON = 0xFFFB7185;

    private TuningHistoryDialog() {}

    @SuppressWarnings("deprecation")
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(Hud.PREFS, Context.MODE_MULTI_PROCESS);
    }

    /** Open the OLED Tuning History dashboard for a specific game from its per-game page. */
    public static void showForGame(Context c, String titleId, String gameName) {
        if (c == null) return;
        TuningStore st = SafTuningStore.openStore(c);
        TuningBaseline.Record prev = (titleId != null && !titleId.isEmpty()) ? TuningBaseline.load(st, titleId) : null;
        String pinKey = (prev != null && prev.pinned) ? TuningBaseline.comboKey(prev.appVersion, prev.driverTag) : "";
        show(c, st, titleId, gameName, "", pinKey);
    }

    /** Open the OLED Tuning History dashboard for a specific titleId (in-game pause / drawer). */
    public static void show(Context c, TuningStore store, String titleId,
                            String activeComboKey, String pinnedComboKey) {
        show(c, store, titleId, null, activeComboKey, pinnedComboKey);
    }

    /** Open the OLED Tuning History dashboard for a specific titleId and optional game name. */
    public static void show(Context c, TuningStore store, String titleId, String gameName,
                            String activeComboKey, String pinnedComboKey) {
        if (c == null) return;
        final TuningStore st = store != null ? store : SafTuningStore.openStore(c);
        final String resolvedId = (titleId != null && !titleId.isEmpty()) ? titleId : findLatestCombosTitleId(c);
        final float dp = c.getResources().getDisplayMetrics().density;

        // Outer modal container with obsidian surface + 1dp border + cyan->violet top specular rim
        LinearLayout outer = new LinearLayout(c);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackground(obsidianFrameBg(dp));

        // 1.5dp cyan-to-violet top-edge specular rim highlight
        View rim = new View(c);
        GradientDrawable rimBg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[] {0x0006B6D4, 0x8806B6D4, 0x888B5CF6, 0x008B5CF6});
        rim.setBackground(rimBg);
        outer.addView(rim, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(2, Math.round(1.5f * dp))));

        LinearLayout body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(12 * dp);
        body.setPadding(pad, Math.round(10 * dp), pad, pad);
        outer.addView(body, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // ---- Header: 3dp vertical accent bar + TUNING HISTORY + subtitle + <shown>/<total> COMBOS pill ----
        LinearLayout header = new LinearLayout(c);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        View accentBar = new View(c);
        GradientDrawable accBg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {COL_CYAN, COL_MINT});
        accBg.setCornerRadius(2 * dp);
        accentBar.setBackground(accBg);
        header.addView(accentBar, new LinearLayout.LayoutParams(Math.round(3 * dp), Math.round(28 * dp)));

        LinearLayout titleCol = new LinearLayout(c);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tcLp.leftMargin = Math.round(8 * dp);

        TextView titleTv = new TextView(c);
        titleTv.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        titleTv.setTextSize(13.5f);
        titleTv.setLetterSpacing(0.06f);
        titleTv.setTextColor(COL_TEXT);
        titleTv.setText("TUNING HISTORY");
        titleCol.addView(titleTv);

        TextView subTv = new TextView(c);
        subTv.setTypeface(Typeface.MONOSPACE);
        subTv.setTextSize(9.5f);
        subTv.setTextColor(COL_SUB);
        subTv.setSingleLine(true);
        String idPart = (resolvedId != null && !resolvedId.isEmpty()) ? resolvedId : "No title";
        String subStr = (gameName != null && !gameName.isEmpty())
                ? (idPart + " · " + gameName)
                : (idPart + " · " + st.label());
        subTv.setText(subStr);
        titleCol.addView(subTv);
        header.addView(titleCol, tcLp);

        TextView countPill = new TextView(c);
        countPill.setTypeface(Typeface.MONOSPACE);
        countPill.setTextSize(9.5f);
        countPill.setTextColor(0xFF38BDF8);
        countPill.setSingleLine(true);
        countPill.setPadding(Math.round(8 * dp), Math.round(3 * dp), Math.round(8 * dp), Math.round(3 * dp));
        countPill.setBackground(pillBg(COL_TRACK, COL_TRACK_BORDER, 10 * dp));
        header.addView(countPill);
        body.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // ---- Metric tab bar: recessed track (#080B12) with blue->cyan active gradient pill ----
        HorizontalScrollView tabScroll = new HorizontalScrollView(c);
        tabScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabTrack = new LinearLayout(c);
        tabTrack.setOrientation(LinearLayout.HORIZONTAL);
        tabTrack.setPadding(Math.round(3 * dp), Math.round(3 * dp), Math.round(3 * dp), Math.round(3 * dp));
        tabTrack.setBackground(pillBg(COL_TRACK, COL_TRACK_BORDER, 9 * dp));
        tabScroll.addView(tabTrack);
        LinearLayout.LayoutParams tsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tsLp.topMargin = Math.round(9 * dp);
        body.addView(tabScroll, tsLp);

        // ---- Recency filter row (LAST 5 10 25 100 All) + Overall legend (Lock 60 / HR 40) ----
        LinearLayout filterRow = new LinearLayout(c);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams frLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        frLp.topMargin = Math.round(7 * dp);
        frLp.bottomMargin = Math.round(6 * dp);

        TextView lastLbl = new TextView(c);
        lastLbl.setTypeface(Typeface.MONOSPACE);
        lastLbl.setTextSize(9f);
        lastLbl.setTextColor(COL_DIM);
        lastLbl.setText("LAST ");
        filterRow.addView(lastLbl);

        LinearLayout recencyGroup = new LinearLayout(c);
        recencyGroup.setOrientation(LinearLayout.HORIZONTAL);
        recencyGroup.setGravity(Gravity.CENTER_VERTICAL);
        filterRow.addView(recencyGroup, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout legendGroup = new LinearLayout(c);
        legendGroup.setOrientation(LinearLayout.HORIZONTAL);
        legendGroup.setGravity(Gravity.CENTER_VERTICAL);
        legendGroup.addView(makeLegendItem(c, dp, "Lock 60", 0xFF173FBA, 0xFF38BDF8));
        View legGap = new View(c);
        legendGroup.addView(legGap, new LinearLayout.LayoutParams(Math.round(8 * dp), 1));
        legendGroup.addView(makeLegendItem(c, dp, "HR 40", 0xFF059669, 0xFF6EE7B7));
        filterRow.addView(legendGroup);
        body.addView(filterRow, frLp);

        // ---- Main vertical scroll area holding chart + inspect/runs panel ----
        ScrollView mainScroll = new ScrollView(c);
        LinearLayout scrollContent = new LinearLayout(c);
        scrollContent.setOrientation(LinearLayout.VERTICAL);
        mainScroll.addView(scrollContent, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        HorizontalScrollView chartHScroll = new HorizontalScrollView(c);
        chartHScroll.setHorizontalScrollBarEnabled(false);
        TuningHistoryView chart = new TuningHistoryView(c);
        chartHScroll.addView(chart, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        chartHScroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> chart.setMinViewportWidth(r - l));
        scrollContent.addView(chartHScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // ---- Inline Undo banner (hidden until a run is pruned) ----
        LinearLayout undoBar = new LinearLayout(c);
        undoBar.setOrientation(LinearLayout.HORIZONTAL);
        undoBar.setGravity(Gravity.CENTER_VERTICAL);
        undoBar.setPadding(Math.round(10 * dp), Math.round(6 * dp), Math.round(10 * dp), Math.round(6 * dp));
        undoBar.setBackground(pillBg(0xFF1F1625, 0xFF7C3AED, 8 * dp));
        undoBar.setVisibility(View.GONE);
        TextView undoMsg = new TextView(c);
        undoMsg.setTypeface(Typeface.MONOSPACE);
        undoMsg.setTextSize(9.5f);
        undoMsg.setTextColor(COL_TEXT);
        undoBar.addView(undoMsg, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView undoBtn = new TextView(c);
        undoBtn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        undoBtn.setTextSize(10f);
        undoBtn.setTextColor(0xFF38BDF8);
        undoBtn.setText("UNDO");
        undoBtn.setPadding(Math.round(8 * dp), Math.round(2 * dp), Math.round(4 * dp), Math.round(2 * dp));
        undoBtn.setClickable(true);
        undoBar.addView(undoBtn);
        LinearLayout.LayoutParams ubLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ubLp.topMargin = Math.round(6 * dp);
        scrollContent.addView(undoBar, ubLp);

        // ---- Tap-to-Inspect Card / Inline Individual Runs Panel ----
        LinearLayout inspectCard = new LinearLayout(c);
        inspectCard.setOrientation(LinearLayout.HORIZONTAL);
        inspectCard.setBackground(pillBg(COL_CARD, COL_CARD_BORDER, 10 * dp));
        inspectCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        icLp.topMargin = Math.round(8 * dp);
        scrollContent.addView(inspectCard, icLp);

        int maxBodyH = Math.round(c.getResources().getDisplayMetrics().heightPixels * 0.62f);
        body.addView(mainScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.min(Math.round(460 * dp), maxBodyH)));

        // ---- State ----
        final TuningBaseline.HistoryMetric[] allMetrics = TuningBaseline.HistoryMetric.values();
        final TuningBaseline.HistoryMetric[] curMetric = {TuningBaseline.HistoryMetric.OVERALL};
        final int[] curLimit = {prefs(c).getInt(PREF_LIMIT, 10)};
        final int[] selIdx = {-1};
        final List<TuningBaseline.ComboStats>[] visibleRef = new List[] {new ArrayList<>()};
        final List<TuningBaseline.RunEntry>[] allRunsRef = new List[] {new ArrayList<>()};
        final TuningBaseline.RunEntry[] lastDeleted = {null};
        final int[] lastDeletedIdx = {-1};

        final TextView[] tabViews = new TextView[allMetrics.length];
        final TextView[] recViews = new TextView[RECENCY_OPTS.length];
        final Runnable[] refreshRef = new Runnable[1];

        Runnable rebuildInspect = () -> {
            inspectCard.removeAllViews();
            List<TuningBaseline.ComboStats> vis = visibleRef[0];
            if (vis.isEmpty() || selIdx[0] < 0 || selIdx[0] >= vis.size()) {
                inspectCard.setVisibility(View.GONE);
                return;
            }
            inspectCard.setVisibility(View.VISIBLE);
            TuningBaseline.ComboStats sel = vis.get(selIdx[0]);
            String selKey = TuningBaseline.comboKey(sel.appVersion, sel.driverTag);

            // Left cyan-to-mint accent stripe
            View stripe = new View(c);
            GradientDrawable stBg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[] {COL_CYAN, COL_MINT});
            stBg.setCornerRadius(2 * dp);
            stripe.setBackground(stBg);
            LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(Math.round(3 * dp), LinearLayout.LayoutParams.MATCH_PARENT);
            stLp.setMargins(Math.round(4 * dp), Math.round(6 * dp), 0, Math.round(6 * dp));
            inspectCard.addView(stripe, stLp);

            LinearLayout inner = new LinearLayout(c);
            inner.setOrientation(LinearLayout.VERTICAL);
            int ip = Math.round(10 * dp);
            inner.setPadding(ip, Math.round(8 * dp), ip, Math.round(8 * dp));
            inspectCard.addView(inner, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            // Header row: SELECTED COMBO · #k OF N + driver_tag + app_version | big score /100
            LinearLayout topRow = new LinearLayout(c);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout metaCol = new LinearLayout(c);
            metaCol.setOrientation(LinearLayout.VERTICAL);
            TextView kicker = new TextView(c);
            kicker.setTypeface(Typeface.MONOSPACE);
            kicker.setTextSize(8.5f);
            kicker.setTextColor(0xFF38BDF8);
            kicker.setText("SELECTED COMBO · #" + (selIdx[0] + 1) + " OF " + vis.size());
            metaCol.addView(kicker);

            TextView drvTv = new TextView(c);
            drvTv.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            drvTv.setTextSize(12.5f);
            drvTv.setTextColor(COL_TEXT);
            drvTv.setText(sel.driverTag.isEmpty() ? "(unknown driver)" : sel.driverTag);
            metaCol.addView(drvTv);

            TextView metaSub = new TextView(c);
            metaSub.setTypeface(Typeface.MONOSPACE);
            metaSub.setTextSize(9f);
            metaSub.setTextColor(COL_SUB);
            metaSub.setText((sel.appVersion.isEmpty() ? "" : sel.appVersion + " · ")
                    + sel.runs + (sel.runs == 1 ? " run · " : " runs · ")
                    + (sel.activeFrames >= 1000 ? String.format(Locale.ROOT, "%.1fk f", sel.activeFrames / 1000.0) : sel.activeFrames + "f"));
            metaCol.addView(metaSub);
            topRow.addView(metaCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            float lockPts = TuningBaseline.lockScore(sel.avgLock);
            float hrPts = TuningBaseline.hrScore(sel.avgHeadroomP90Ms);
            float totalPts = Math.min(100f, lockPts + hrPts);
            LinearLayout scoreCol = new LinearLayout(c);
            scoreCol.setOrientation(LinearLayout.HORIZONTAL);
            scoreCol.setGravity(Gravity.BOTTOM);
            TextView bigScore = new TextView(c);
            bigScore.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            bigScore.setTextSize(20f);
            bigScore.setTextColor(totalPts >= 75f ? COL_MINT : totalPts >= 45f ? 0xFF38BDF8 : 0xFFFBBF24);
            bigScore.setText(String.format(Locale.ROOT, "%.1f", totalPts));
            scoreCol.addView(bigScore);
            TextView denom = new TextView(c);
            denom.setTypeface(Typeface.MONOSPACE);
            denom.setTextSize(10f);
            denom.setTextColor(COL_DIM);
            denom.setText(" /100");
            scoreCol.addView(denom);
            topRow.addView(scoreCol);
            inner.addView(topRow, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            // Mini gauges row: LOCK <pct>% (lockPts/60) | p90 HR <ms> (hrPts/40) | MARGIN <val>
            LinearLayout gauges = new LinearLayout(c);
            gauges.setOrientation(LinearLayout.HORIZONTAL);
            gauges.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            gLp.topMargin = Math.round(7 * dp);

            gauges.addView(makeMiniGauge(c, dp,
                    String.format(Locale.ROOT, "LOCK %.1f%%", sel.avgLock),
                    String.format(Locale.ROOT, "%.1f/60", lockPts),
                    lockPts / 60f, 0xFF173FBA, 0xFF38BDF8),
                    new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            View gSpacer = new View(c);
            gauges.addView(gSpacer, new LinearLayout.LayoutParams(Math.round(8 * dp), 1));

            boolean hrPos = Float.isNaN(sel.avgHeadroomP90Ms) || sel.avgHeadroomP90Ms >= 0f;
            gauges.addView(makeMiniGauge(c, dp,
                    String.format(Locale.ROOT, "p90 HR %+.1fms", sel.avgHeadroomP90Ms),
                    String.format(Locale.ROOT, "%.1f/40", hrPts),
                    hrPts / 40f, hrPos ? 0xFF059669 : 0xFFB45309, hrPos ? 0xFF6EE7B7 : 0xFFFBBF24),
                    new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView mBadge = new TextView(c);
            mBadge.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            mBadge.setTextSize(9.5f);
            mBadge.setTextColor(COL_TEXT);
            mBadge.setText(String.format(Locale.ROOT, "M %.0f", sel.avgMargin));
            mBadge.setPadding(Math.round(7 * dp), Math.round(5 * dp), Math.round(7 * dp), Math.round(5 * dp));
            mBadge.setBackground(pillBg(COL_TRACK, COL_TRACK_BORDER, 6 * dp));
            LinearLayout.LayoutParams mbLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            mbLp.leftMargin = Math.round(8 * dp);
            gauges.addView(mBadge, mbLp);
            inner.addView(gauges, gLp);

            // Individual runs list with red-glass × prune buttons
            List<TuningBaseline.RunEntry> allRuns = allRunsRef[0];
            List<Integer> matchIdx = new ArrayList<>();
            for (int ri = allRuns.size() - 1; ri >= 0; ri--) {
                TuningBaseline.RunEntry re = allRuns.get(ri);
                if (selKey.equals(TuningBaseline.comboKey(re.appVersion, re.driverTag))) matchIdx.add(ri);
            }
            if (!matchIdx.isEmpty()) {
                TextView runsHdr = new TextView(c);
                runsHdr.setTypeface(Typeface.MONOSPACE);
                runsHdr.setTextSize(8.5f);
                runsHdr.setTextColor(COL_DIM);
                runsHdr.setText("INDIVIDUAL RUNS (" + matchIdx.size() + ")");
                LinearLayout.LayoutParams rhLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rhLp.topMargin = Math.round(8 * dp);
                rhLp.bottomMargin = Math.round(3 * dp);
                inner.addView(runsHdr, rhLp);

                int shownRuns = Math.min(matchIdx.size(), 8);
                for (int k = 0; k < shownRuns; k++) {
                    final int runIndex = matchIdx.get(k);
                    TuningBaseline.RunEntry re = allRuns.get(runIndex);
                    LinearLayout rRow = new LinearLayout(c);
                    rRow.setOrientation(LinearLayout.HORIZONTAL);
                    rRow.setGravity(Gravity.CENTER_VERTICAL);
                    rRow.setPadding(Math.round(6 * dp), Math.round(4 * dp), Math.round(4 * dp), Math.round(4 * dp));
                    rRow.setBackground(pillBg(COL_TRACK, 0xFF151C2B, 6 * dp));

                    TextView rTxt = new TextView(c);
                    rTxt.setTypeface(Typeface.MONOSPACE);
                    rTxt.setTextSize(9f);
                    rTxt.setTextColor(COL_SUB);
                    rTxt.setSingleLine(true);
                    String tsShort = re.ts.length() >= 16 ? re.ts.substring(5, 16).replace('T', ' ') : re.ts;
                    rTxt.setText(String.format(Locale.ROOT, "%s · %df · %.1f%% · %+.1fms",
                            tsShort, re.activeFrames, re.avgLock, re.avgHeadroomP90Ms));
                    rRow.addView(rTxt, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                    // Red-glass × prune button
                    TextView delBtn = new TextView(c);
                    delBtn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                    delBtn.setTextSize(11f);
                    delBtn.setTextColor(COL_DEL_ICON);
                    delBtn.setText("×");
                    delBtn.setGravity(Gravity.CENTER);
                    delBtn.setBackground(pillBg(COL_DEL_BG, COL_DEL_BORDER, 5 * dp));
                    delBtn.setClickable(true);
                    delBtn.setOnClickListener(v -> {
                        if (resolvedId == null || resolvedId.isEmpty()) return;
                        TuningBaseline.RunEntry removed = TuningBaseline.deleteRunAndRebuild(st, resolvedId, runIndex);
                        if (removed != null) {
                            lastDeleted[0] = removed;
                            lastDeletedIdx[0] = runIndex;
                            undoMsg.setText("Removed run (" + removed.activeFrames + "f)");
                            undoBar.setVisibility(View.VISIBLE);
                            refreshRef[0].run();
                        }
                    });
                    LinearLayout.LayoutParams dbLp = new LinearLayout.LayoutParams(Math.round(22 * dp), Math.round(20 * dp));
                    dbLp.leftMargin = Math.round(6 * dp);
                    rRow.addView(delBtn, dbLp);

                    LinearLayout.LayoutParams rrLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    rrLp.topMargin = Math.round(3 * dp);
                    inner.addView(rRow, rrLp);
                }
            }
        };

        undoBtn.setOnClickListener(v -> {
            if (lastDeleted[0] != null && resolvedId != null && !resolvedId.isEmpty()) {
                TuningBaseline.restoreRunAndRebuild(st, resolvedId, lastDeleted[0], lastDeletedIdx[0]);
                lastDeleted[0] = null;
                lastDeletedIdx[0] = -1;
                undoBar.setVisibility(View.GONE);
                refreshRef[0].run();
            }
        });

        refreshRef[0] = () -> {
            List<TuningBaseline.RunEntry> runs = (resolvedId != null && !resolvedId.isEmpty())
                    ? TuningBaseline.loadRuns(st, resolvedId) : new ArrayList<>();
            allRunsRef[0] = runs;
            Map<String, List<TuningBaseline.RunEntry>> grouped = TuningBaseline.groupRunsByCombo(runs);

            Map<String, TuningBaseline.ComboStats> combos = (resolvedId != null && !resolvedId.isEmpty())
                    ? TuningBaseline.loadCombos(st, TuningBaseline.combosName(resolvedId))
                    : java.util.Collections.emptyMap();
            if (combos.isEmpty() && !runs.isEmpty()) {
                combos = TuningBaseline.rebuildCombosFromRuns(runs);
            }

            // Preview slice size to decide chronological (dense vertical, >5) vs ranked horizontal (<=5)
            int totalCombos = combos.size();
            int shownCount = curLimit[0] > 0 ? Math.min(totalCombos, curLimit[0]) : totalCombos;
            boolean chronological = curMetric[0] == TuningBaseline.HistoryMetric.OVERALL && shownCount > 5;
            List<TuningBaseline.ComboStats> visible = TuningBaseline.sliceRecentCombos(
                    combos, curLimit[0], chronological, curMetric[0]);
            visibleRef[0] = visible;

            countPill.setText(visible.size() + " / " + totalCombos + " COMBOS");
            legendGroup.setVisibility(curMetric[0] == TuningBaseline.HistoryMetric.OVERALL ? View.VISIBLE : View.GONE);

            // Default selection: newest (rightmost) in chronological mode, or #1 (index 0) in ranked mode
            if (visible.isEmpty()) {
                selIdx[0] = -1;
            } else if (selIdx[0] < 0 || selIdx[0] >= visible.size()) {
                selIdx[0] = chronological ? (visible.size() - 1) : 0;
            }

            // Update metric tab pills
            for (int i = 0; i < allMetrics.length; i++) {
                boolean on = allMetrics[i] == curMetric[0];
                tabViews[i].setTextColor(on ? 0xFFFFFFFF : COL_SUB);
                tabViews[i].setBackground(on ? activeTabBg(dp) : null);
            }
            // Update recency pills
            for (int i = 0; i < RECENCY_OPTS.length; i++) {
                boolean on = RECENCY_OPTS[i] == curLimit[0];
                recViews[i].setTextColor(on ? 0xFF38BDF8 : COL_DIM);
                recViews[i].setBackground(on ? pillBg(0xFF132238, 0xFF0EA5E9, 6 * dp) : pillBg(COL_TRACK, COL_TRACK_BORDER, 6 * dp));
            }

            chart.setData(visible, grouped, curMetric[0], activeComboKey, pinnedComboKey, selIdx[0]);
            rebuildInspect.run();
        };

        chart.setOnSelectListener(idx -> {
            selIdx[0] = idx;
            rebuildInspect.run();
        });

        // Populate metric tabs
        for (int i = 0; i < allMetrics.length; i++) {
            final TuningBaseline.HistoryMetric m = allMetrics[i];
            TextView tv = new TextView(c);
            tv.setSingleLine(true);
            tv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            tv.setTextSize(10f);
            tv.setText(m.label);
            tv.setPadding(Math.round(10 * dp), Math.round(5 * dp), Math.round(10 * dp), Math.round(5 * dp));
            tv.setClickable(true);
            tv.setOnClickListener(v -> {
                curMetric[0] = m;
                selIdx[0] = -1;
                refreshRef[0].run();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = Math.round(2 * dp);
            tabTrack.addView(tv, lp);
            tabViews[i] = tv;
        }

        // Populate recency filter pills
        for (int i = 0; i < RECENCY_OPTS.length; i++) {
            final int lim = RECENCY_OPTS[i];
            TextView tv = new TextView(c);
            tv.setSingleLine(true);
            tv.setTypeface(Typeface.MONOSPACE);
            tv.setTextSize(9f);
            tv.setText(lim == 0 ? "All" : String.valueOf(lim));
            tv.setPadding(Math.round(6 * dp), Math.round(2 * dp), Math.round(6 * dp), Math.round(2 * dp));
            tv.setClickable(true);
            tv.setOnClickListener(v -> {
                curLimit[0] = lim;
                prefs(c).edit().putInt(PREF_LIMIT, lim).apply();
                selIdx[0] = -1;
                refreshRef[0].run();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = Math.round(4 * dp);
            recencyGroup.addView(tv, lp);
            recViews[i] = tv;
        }

        refreshRef[0].run();

        AlertDialog dlg = new AlertDialog.Builder(c)
                .setView(outer)
                .setPositiveButton("Close", null)
                .create();
        dlg.show();
        Window win = dlg.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(COL_SURFACE));
        }
    }

    /** Convenience overload for Overlay/Settings home (discovers the most recent title's combos_<titleid>.json). */
    public static void showLatest(Context c) {
        String tid = findLatestCombosTitleId(c);
        TuningStore st = SafTuningStore.openStore(c);
        TuningBaseline.Record prev = tid != null ? TuningBaseline.load(st, tid) : null;
        String pinKey = (prev != null && prev.pinned) ? TuningBaseline.comboKey(prev.appVersion, prev.driverTag) : "";
        show(c, st, tid, "", pinKey);
    }

    private static View makeLegendItem(Context c, float dp, String label, int colLo, int colHi) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        View sq = new View(c);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[] {colLo, colHi});
        g.setCornerRadius(2 * dp);
        sq.setBackground(g);
        box.addView(sq, new LinearLayout.LayoutParams(Math.round(8 * dp), Math.round(8 * dp)));
        TextView tv = new TextView(c);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(8.5f);
        tv.setTextColor(COL_SUB);
        tv.setText(" " + label);
        box.addView(tv);
        return box;
    }

    private static View makeMiniGauge(Context c, float dp, String leftLbl, String rightLbl,
                                      float frac, int colLo, int colHi) {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout hdr = new LinearLayout(c);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        TextView l = new TextView(c);
        l.setTypeface(Typeface.MONOSPACE);
        l.setTextSize(8.5f);
        l.setTextColor(COL_TEXT);
        l.setSingleLine(true);
        l.setText(leftLbl);
        hdr.addView(l, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView r = new TextView(c);
        r.setTypeface(Typeface.MONOSPACE);
        r.setTextSize(8.5f);
        r.setTextColor(COL_SUB);
        r.setText(rightLbl);
        hdr.addView(r);
        col.addView(hdr);

        LinearLayout track = new LinearLayout(c);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setBackground(pillBg(COL_TRACK, COL_TRACK_BORDER, 3 * dp));
        float clamped = Math.max(0.02f, Math.min(1f, frac));
        View fill = new View(c);
        GradientDrawable fg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[] {colLo, colHi});
        fg.setCornerRadius(3 * dp);
        fill.setBackground(fg);
        track.addView(fill, new LinearLayout.LayoutParams(0, Math.round(6 * dp), clamped));
        if (clamped < 1f) {
            track.addView(new View(c), new LinearLayout.LayoutParams(0, Math.round(6 * dp), 1f - clamped));
        }
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(6 * dp));
        tLp.topMargin = Math.round(3 * dp);
        col.addView(track, tLp);
        return col;
    }

    private static GradientDrawable obsidianFrameBg(float dp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(COL_SURFACE);
        d.setStroke(Math.max(1, Math.round(dp)), COL_BORDER);
        return d;
    }

    private static LayerDrawable activeTabBg(float dp) {
        GradientDrawable grad = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[] {COL_BLUE, COL_SKY});
        grad.setCornerRadius(7 * dp);
        GradientDrawable shine = new GradientDrawable();
        shine.setColor(0x33FFFFFF);
        shine.setCornerRadius(7 * dp);
        LayerDrawable ld = new LayerDrawable(new GradientDrawable[] {shine, grad});
        ld.setLayerInset(1, 0, Math.max(1, Math.round(dp)), 0, 0);
        return ld;
    }

    private static GradientDrawable pillBg(int fill, int stroke, float r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(r);
        d.setStroke(1, stroke);
        return d;
    }

    private static String findLatestCombosTitleId(Context c) {
        File dir = SafTuningStore.resolveLocalDir(c);
        String best = latestCombosIn(dir);
        if (best != null) return best;
        File ext = c.getExternalFilesDir(null);
        if (ext != null && !ext.equals(dir)) best = latestCombosIn(ext);
        return best;
    }

    private static String latestCombosIn(File dir) {
        if (dir == null || !dir.isDirectory()) return null;
        File[] files = dir.listFiles((d, n) -> n.startsWith("combos_") && n.endsWith(".json"));
        if (files == null || files.length == 0) return null;
        File newest = files[0];
        for (File f : files) if (f.lastModified() > newest.lastModified()) newest = f;
        String name = newest.getName();
        return name.substring("combos_".length(), name.length() - ".json".length());
    }
}
