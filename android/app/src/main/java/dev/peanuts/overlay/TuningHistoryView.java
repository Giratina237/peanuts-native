package dev.peanuts.overlay;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.util.Collections;
import java.util.List;

/**
 * Pure Android Canvas horizontal ranked bar chart comparing <app_version> · <driver_tag>
 * combos from combos_<titleid>.json across LOCK %, p90 HR, p50 HR, and Margin.
 *
 * For headroom metrics (p90 HR / p50 HR), draws a vertical 0 ms axis so negative (red)
 * vs. positive (green/amber) headroom is immediately clear.
 */
public final class TuningHistoryView extends View {
    private static final int COL_ROW_ACTIVE = 0x2638BDF8;   // subtle cyan highlight for active combo
    private static final int COL_ACCENT = 0xFF38BDF8;       // active combo stripe & badge
    private static final int COL_PIN = 0xFFF59E0B;          // pinned baseline border & badge
    private static final int COL_TRACK = 0xFF1F2937;
    private static final int COL_AXIS = 0x889CA3AF;
    private static final int COL_TEXT = 0xFFF3F4F6;
    private static final int COL_SUB = 0xFF9CA3AF;
    private static final int COL_GREEN = 0xFF4CAF50;
    private static final int COL_AMBER = 0xFFF59E0B;
    private static final int COL_RED = 0xFFF44336;
    private static final int COL_DIM = 0xFF6B7280;

    private final float dp;
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint axisPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private List<TuningBaseline.ComboStats> items = Collections.emptyList();
    private TuningBaseline.HistoryMetric metric = TuningBaseline.HistoryMetric.LOCK;
    private String activeComboKey = "";
    private String pinnedComboKey = "";

    public TuningHistoryView(Context c) {
        super(c);
        this.dp = c.getResources().getDisplayMetrics().density;

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(Math.max(1f, dp));

        axisPaint.setColor(COL_AXIS);
        axisPaint.setStrokeWidth(Math.max(1f, 1.2f * dp));

        Typeface mono = Typeface.MONOSPACE;
        labelPaint.setTypeface(mono);
        labelPaint.setTextSize(11f * dp);
        labelPaint.setColor(COL_TEXT);

        subPaint.setTypeface(mono);
        subPaint.setTextSize(9.5f * dp);
        subPaint.setColor(COL_SUB);

        valPaint.setTypeface(mono);
        valPaint.setTextSize(11f * dp);
        valPaint.setTextAlign(Paint.Align.RIGHT);

        badgePaint.setTypeface(mono);
        badgePaint.setTextSize(8.5f * dp);
    }

    public void setData(List<TuningBaseline.ComboStats> ranked,
                        TuningBaseline.HistoryMetric metric,
                        String activeComboKey,
                        String pinnedComboKey) {
        this.items = ranked != null ? ranked : Collections.emptyList();
        this.metric = metric != null ? metric : TuningBaseline.HistoryMetric.LOCK;
        this.activeComboKey = activeComboKey != null ? activeComboKey : "";
        this.pinnedComboKey = pinnedComboKey != null ? pinnedComboKey : "";
        requestLayout();
        invalidate();
    }

    private int rowHeightPx() { return Math.round(56 * dp); }
    private int headerPx() { return metric.isHeadroom() ? Math.round(18 * dp) : Math.round(6 * dp); }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        if (w <= 0) w = Math.round(320 * dp);
        int h = items.isEmpty()
                ? Math.round(80 * dp)
                : headerPx() + items.size() * rowHeightPx() + Math.round(8 * dp);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        if (w <= 0) return;

        if (items.isEmpty()) {
            subPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("No saved runs yet (play >= 10s of 3D gameplay)", w * 0.5f, getHeight() * 0.55f, subPaint);
            subPaint.setTextAlign(Paint.Align.LEFT);
            return;
        }

        float pad = 8 * dp;
        float barLeft = pad + 4 * dp;
        float valW = 68 * dp;
        float barRight = Math.max(barLeft + 40 * dp, w - pad - valW - 6 * dp);
        float barSpan = barRight - barLeft;
        int rowH = rowHeightPx();
        int topOff = headerPx();

        // Compute scale for headroom diverging axis (always includes 0 ms)
        float minHr = -2.0f, maxHr = 2.0f;
        if (metric.isHeadroom()) {
            for (TuningBaseline.ComboStats c : items) {
                float v = metric.valueOf(c);
                if (!Float.isNaN(v)) {
                    if (v < minHr) minHr = v;
                    if (v > maxHr) maxHr = v;
                }
            }
            // Add small breathing room
            minHr = Math.min(-1.0f, minHr * 1.12f);
            maxHr = Math.max(1.0f, maxHr * 1.12f);
        }

        float zeroX = metric.isHeadroom()
                ? barLeft + barSpan * (-minHr / (maxHr - minHr))
                : barLeft;

        // Draw top "0 ms" label & full-height vertical 0 ms axis for headroom metrics
        if (metric.isHeadroom()) {
            subPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("0 ms", zeroX, 12 * dp, subPaint);
            subPaint.setTextAlign(Paint.Align.LEFT);
        }

        for (int i = 0; i < items.size(); i++) {
            TuningBaseline.ComboStats c = items.get(i);
            String key = TuningBaseline.comboKey(c.appVersion, c.driverTag);
            boolean isActive = !activeComboKey.isEmpty() && activeComboKey.equals(key);
            boolean isPinned = !pinnedComboKey.isEmpty() && pinnedComboKey.equals(key);
            boolean isBest = (i == 0 && items.size() > 1 && !Float.isNaN(metric.valueOf(c)));

            float y0 = topOff + i * rowH;
            float y1 = y0 + rowH - 4 * dp;

            // Highlight active combo and/or pinned baseline
            if (isActive) {
                bgPaint.setColor(COL_ROW_ACTIVE);
                rect.set(pad * 0.5f, y0, w - pad * 0.5f, y1);
                canvas.drawRoundRect(rect, 6 * dp, 6 * dp, bgPaint);
                bgPaint.setColor(COL_ACCENT);
                rect.set(pad * 0.5f, y0 + 4 * dp, pad * 0.5f + 3 * dp, y1 - 4 * dp);
                canvas.drawRoundRect(rect, 2 * dp, 2 * dp, bgPaint);
            }
            if (isPinned) {
                strokePaint.setColor(COL_PIN);
                rect.set(pad * 0.5f, y0, w - pad * 0.5f, y1);
                canvas.drawRoundRect(rect, 6 * dp, 6 * dp, strokePaint);
            }

            // Row header: combo label + inline badges
            String title = TuningBaseline.formatTagPair(c.appVersion, c.driverTag);
            if (title.isEmpty()) title = "(unknown)";
            StringBuilder badges = new StringBuilder();
            if (isActive) badges.append(" [ACTIVE]");
            if (isPinned) badges.append(" [PIN]");
            if (isBest) badges.append(" [BEST]");
            String badgeStr = badges.toString();

            float titleY = y0 + 14 * dp;
            float maxTitleW = Math.max(40 * dp, (w - pad * 2) - (badgeStr.isEmpty() ? 0f : badgePaint.measureText(badgeStr) + 6 * dp));
            String clipped = ellipsize(title, labelPaint, maxTitleW);
            canvas.drawText(clipped, barLeft, titleY, labelPaint);
            if (!badgeStr.isEmpty()) {
                badgePaint.setColor(isPinned ? COL_PIN : isActive ? COL_ACCENT : COL_GREEN);
                canvas.drawText(badgeStr, barLeft + labelPaint.measureText(clipped) + 2 * dp, titleY, badgePaint);
            }

            // Bar track
            float barTop = y0 + 21 * dp;
            float barBot = barTop + 11 * dp;
            bgPaint.setColor(COL_TRACK);
            rect.set(barLeft, barTop, barRight, barBot);
            canvas.drawRoundRect(rect, 4 * dp, 4 * dp, bgPaint);

            // Bar fill + exact value
            float v = metric.valueOf(c);
            int col = colorFor(metric, v);
            if (!Float.isNaN(v)) {
                barPaint.setColor(col);
                if (metric.isHeadroom()) {
                    float vx = barLeft + barSpan * ((v - minHr) / (maxHr - minHr));
                    vx = Math.max(barLeft, Math.min(barRight, vx));
                    float l = Math.min(zeroX, vx), r = Math.max(zeroX, vx);
                    if (r - l < 2 * dp) r = Math.min(barRight, l + 2 * dp);
                    rect.set(l, barTop, r, barBot);
                } else {
                    float frac = Math.max(0f, Math.min(1f, v / 100f));
                    float r = barLeft + Math.max(2 * dp, barSpan * frac);
                    rect.set(barLeft, barTop, r, barBot);
                }
                canvas.drawRoundRect(rect, 4 * dp, 4 * dp, barPaint);
            }
            valPaint.setColor(col);
            canvas.drawText(metric.formatValue(v), w - pad, barBot - 1 * dp, valPaint);

            // Subtitle: <runs> runs · <active_frames>f
            String sub = c.runs + (c.runs == 1 ? " run · " : " runs · ") + c.activeFrames + "f";
            canvas.drawText(sub, barLeft, y1 - 5 * dp, subPaint);
        }

        // Draw vertical 0 ms axis line over bars for headroom metrics
        if (metric.isHeadroom()) {
            canvas.drawLine(zeroX, topOff, zeroX, topOff + items.size() * rowH - 4 * dp, axisPaint);
        }
    }

    private static int colorFor(TuningBaseline.HistoryMetric m, float v) {
        if (Float.isNaN(v)) return COL_DIM;
        switch (m) {
            case LOCK: return v >= 99f ? COL_GREEN : v >= 95f ? COL_AMBER : COL_RED;
            case HR_P90:
            case HR_P50: return v >= 2.0f ? COL_GREEN : v >= 0f ? COL_AMBER : COL_RED;
            case MARGIN: return v >= 25f ? COL_GREEN : v >= 10f ? COL_AMBER : COL_RED;
            default: return COL_TEXT;
        }
    }

    private static String ellipsize(String s, Paint p, float maxW) {
        if (p.measureText(s) <= maxW) return s;
        String ell = "…";
        float ew = p.measureText(ell);
        int n = s.length();
        while (n > 1 && p.measureText(s, 0, n) + ew > maxW) n--;
        return s.substring(0, n) + ell;
    }
}
