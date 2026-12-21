package dev.peanuts.overlay;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.List;
import java.util.Map;

/**
 * Modal dialog hosting {@link TuningHistoryView} with metric selector chips
 * (LOCK % | p90 HR | p50 HR | Margin), reachable from the Pause Summary Card,
 * the Tuning HUD drawer, and Overlay settings.
 */
public final class TuningHistoryDialog {
    private static final int BG_DIALOG = 0xFF0E1116;
    private static final int BG_CHIP = 0xFF1A1F29;
    private static final int BG_CHIP_ON = 0xFF1E3A5F;
    private static final int BORDER = 0x33FFFFFF;
    private static final int BORDER_ON = 0xFF38BDF8;
    private static final int COL_TEXT = 0xFFF3F4F6;
    private static final int COL_DIM = 0xFF9CA3AF;

    private TuningHistoryDialog() {}

    /** Open the History dialog for a specific titleId (in-game pause / drawer). */
    public static void show(Context c, TuningStore store, String titleId,
                            String activeComboKey, String pinnedComboKey) {
        if (c == null) return;
        TuningStore st = store != null ? store : SafTuningStore.openStore(c);
        String resolvedId = (titleId != null && !titleId.isEmpty()) ? titleId : findLatestCombosTitleId(c);
        Map<String, TuningBaseline.ComboStats> combos = resolvedId != null && !resolvedId.isEmpty()
                ? TuningBaseline.loadCombos(st, TuningBaseline.combosName(resolvedId))
                : java.util.Collections.emptyMap();

        float dp = c.getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG_DIALOG);
        int p = Math.round(12 * dp);
        root.setPadding(p, p, p, p);

        TextView title = new TextView(c);
        title.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        title.setTextSize(13f);
        title.setTextColor(COL_TEXT);
        title.setText("Tuning History" + (resolvedId != null && !resolvedId.isEmpty() ? " · " + resolvedId : ""));
        root.addView(title);

        TextView sub = new TextView(c);
        sub.setTypeface(Typeface.MONOSPACE);
        sub.setTextSize(10f);
        sub.setTextColor(COL_DIM);
        sub.setText("Folder: " + st.label() + " · " + combos.size() + " combo" + (combos.size() == 1 ? "" : "s"));
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Math.round(2 * dp);
        root.addView(sub, subLp);

        // Metric chips row: LOCK % | p90 HR | p50 HR | Margin
        LinearLayout chips = new LinearLayout(c);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setGravity(Gravity.START);
        LinearLayout.LayoutParams chipsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        chipsLp.topMargin = Math.round(8 * dp);
        chipsLp.bottomMargin = Math.round(6 * dp);
        root.addView(chips, chipsLp);

        TuningHistoryView chart = new TuningHistoryView(c);
        TuningBaseline.HistoryMetric[] allMetrics = TuningBaseline.HistoryMetric.values();
        TextView[] chipViews = new TextView[allMetrics.length];
        TuningBaseline.HistoryMetric[] selected = {TuningBaseline.HistoryMetric.LOCK};

        Runnable refresh = () -> {
            for (int i = 0; i < allMetrics.length; i++) {
                boolean on = allMetrics[i] == selected[0];
                chipViews[i].setTextColor(on ? COL_TEXT : COL_DIM);
                chipViews[i].setBackground(chipBg(on ? BG_CHIP_ON : BG_CHIP, on ? BORDER_ON : BORDER, 8 * dp));
            }
            List<TuningBaseline.ComboStats> ranked = TuningBaseline.rankCombos(combos, selected[0]);
            chart.setData(ranked, selected[0], activeComboKey, pinnedComboKey);
        };

        for (int i = 0; i < allMetrics.length; i++) {
            final TuningBaseline.HistoryMetric m = allMetrics[i];
            TextView tv = new TextView(c);
            tv.setSingleLine(true);
            tv.setTypeface(Typeface.MONOSPACE);
            tv.setTextSize(10f);
            tv.setText(m.label);
            tv.setPadding(Math.round(9 * dp), Math.round(4 * dp), Math.round(9 * dp), Math.round(4 * dp));
            tv.setClickable(true);
            tv.setOnClickListener(v -> {
                selected[0] = m;
                refresh.run();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = Math.round(6 * dp);
            chips.addView(tv, lp);
            chipViews[i] = tv;
        }

        ScrollView scroll = new ScrollView(c);
        scroll.addView(chart, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        int maxChartH = Math.round(280 * dp);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, maxChartH));

        refresh.run();

        new AlertDialog.Builder(c)
                .setView(root)
                .setPositiveButton("Close", null)
                .show();
    }

    /** Convenience overload for Overlay settings (discovers the most recent title's combos_<titleid>.json). */
    public static void showLatest(Context c) {
        String tid = findLatestCombosTitleId(c);
        TuningStore st = SafTuningStore.openStore(c);
        TuningBaseline.Record prev = tid != null ? TuningBaseline.load(st, tid) : null;
        String pinKey = (prev != null && prev.pinned) ? TuningBaseline.comboKey(prev.appVersion, prev.driverTag) : "";
        show(c, st, tid, "", pinKey);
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

    private static GradientDrawable chipBg(int fill, int stroke, float r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(r);
        d.setStroke(1, stroke);
        return d;
    }
}
