package dev.peanuts.overlay;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * OLED telemetry Canvas chart for Tuning History:
 * - Overall (visible > 5): Dense chronological vertical stacked bars (Lock 60 + HR 40),
 *   dot-matrix grid, Top-3 staggered orthogonal leader-line callouts, and tap-to-select.
 * - Overall (visible <= 5): Compact ranked horizontal stacked bars with unclipped 2-line headers.
 * - Drill-down tabs (p90 HR, p50 HR, LOCK %, Margin): diverging 0 ms axis, zoomed 70..100% Lock
 *   with dotted 95% target line, auto-scaled Margin, and individual-run spread dots.
 */
public final class TuningHistoryView extends View {
    public interface OnSelectListener {
        void onSelect(int index);
    }

    private static final int COL_TRACK_BG = 0xFF111624;
    private static final int COL_TRACK_STROKE = 0xFF1A2236;
    private static final int COL_GRID = 0x2694A3B8;
    private static final int COL_DOT_MATRIX = 0x1A64748B;
    private static final int COL_AXIS = 0xAA94A3B8;
    private static final int COL_TEXT = 0xFFF3F4F6;
    private static final int COL_SUB = 0xFF94A3B8;
    private static final int COL_DIM = 0xFF64748B;

    private static final int COL_LOCK_LO = 0xFF173FBA;
    private static final int COL_LOCK_HI = 0xFF38BDF8;
    private static final int COL_HR_POS_LO = 0xFF059669;
    private static final int COL_HR_POS_HI = 0xFF6EE7B7;
    private static final int COL_HR_POS_CAP = 0xFFA7F3D0;
    private static final int COL_HR_NEG_LO = 0xFFB45309;
    private static final int COL_HR_NEG_HI = 0xFFFBBF24;
    private static final int COL_HR_NEG_CAP = 0xFFFDE68A;

    private static final int COL_TOP1 = 0xFF34D399;   // mint
    private static final int COL_TOP2 = 0xFF38BDF8;   // cyan
    private static final int COL_TOP3 = 0xFFA78BFA;   // violet
    private static final int COL_PIN = 0xFFF59E0B;
    private static final int COL_RED = 0xFFF44336;
    private static final int COL_TAG_BG = 0xEB0B101B;
    private static final int COL_SPOTLIGHT = 0x18FFFFFF;
    private static final int COL_RUN_DOT = 0xB8FFFFFF;

    private final float dp;
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private List<TuningBaseline.ComboStats> items = Collections.emptyList();
    private Map<String, List<TuningBaseline.RunEntry>> runsByCombo = Collections.emptyMap();
    private TuningBaseline.HistoryMetric metric = TuningBaseline.HistoryMetric.OVERALL;
    private String activeComboKey = "";
    private String pinnedComboKey = "";
    private int selectedIndex = -1;
    private int minViewportWidthPx;
    private OnSelectListener listener;

    // Cached vertical layout geometry for accurate touch hit-testing
    private float vChartLeft, vSlotW;
    private int hRowH;

    public TuningHistoryView(Context c) {
        super(c);
        this.dp = c.getResources().getDisplayMetrics().density;

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(Math.max(1f, dp));

        gridPaint.setColor(COL_GRID);
        gridPaint.setStrokeWidth(Math.max(1f, 0.8f * dp));

        dashPaint.setColor(0x9938BDF8);
        dashPaint.setStyle(Paint.Style.STROKE);
        dashPaint.setStrokeWidth(Math.max(1f, 1.1f * dp));
        dashPaint.setPathEffect(new DashPathEffect(new float[] {4 * dp, 3 * dp}, 0));

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(Math.max(1f, 1.3f * dp));
        linePaint.setStrokeJoin(Paint.Join.ROUND);

        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeWidth(Math.max(2f, 3.6f * dp));
        glowPaint.setStrokeJoin(Paint.Join.ROUND);

        Typeface mono = Typeface.MONOSPACE;
        titlePaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        titlePaint.setTextSize(11.5f * dp);
        titlePaint.setColor(COL_TEXT);

        subPaint.setTypeface(mono);
        subPaint.setTextSize(9f * dp);
        subPaint.setColor(COL_SUB);

        valPaint.setTypeface(mono);
        valPaint.setTextSize(11f * dp);
        valPaint.setTextAlign(Paint.Align.RIGHT);

        badgePaint.setTypeface(mono);
        badgePaint.setTextSize(8.5f * dp);
    }

    public void setOnSelectListener(OnSelectListener l) { this.listener = l; }

    public void setMinViewportWidth(int px) {
        if (px > 0 && px != minViewportWidthPx) {
            minViewportWidthPx = px;
            requestLayout();
        }
    }

    public boolean isDenseVertical() {
        return metric == TuningBaseline.HistoryMetric.OVERALL && items.size() > 5;
    }

    public void setData(List<TuningBaseline.ComboStats> visible,
                        Map<String, List<TuningBaseline.RunEntry>> runsByCombo,
                        TuningBaseline.HistoryMetric metric,
                        String activeComboKey,
                        String pinnedComboKey,
                        int selectedIndex) {
        this.items = visible != null ? visible : Collections.emptyList();
        this.runsByCombo = runsByCombo != null ? runsByCombo : Collections.emptyMap();
        this.metric = metric != null ? metric : TuningBaseline.HistoryMetric.OVERALL;
        this.activeComboKey = activeComboKey != null ? activeComboKey : "";
        this.pinnedComboKey = pinnedComboKey != null ? pinnedComboKey : "";
        this.selectedIndex = (selectedIndex >= 0 && selectedIndex < this.items.size())
                ? selectedIndex : (this.items.isEmpty() ? -1 : 0);
        requestLayout();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int specW = MeasureSpec.getSize(widthMeasureSpec);
        int baseW = Math.max(minViewportWidthPx, specW > 0 ? specW : Math.round(320 * dp));
        if (items.isEmpty()) {
            setMeasuredDimension(baseW, Math.round(92 * dp));
            return;
        }
        if (isDenseVertical()) {
            int yAxisW = Math.round(30 * dp);
            int padR = Math.round(10 * dp);
            int minSlot = Math.round(24 * dp);   // >= 18dp tappable bar + gap
            int neededW = items.size() > 14 ? (yAxisW + padR + items.size() * minSlot) : baseW;
            int w = Math.max(baseW, neededW);
            int h = Math.round(238 * dp);
            setMeasuredDimension(w, h);
        } else {
            hRowH = Math.round(metric == TuningBaseline.HistoryMetric.OVERALL ? 66 * dp : 58 * dp);
            int headH = (metric.isHeadroom() || metric == TuningBaseline.HistoryMetric.LOCK)
                    ? Math.round(20 * dp) : Math.round(8 * dp);
            int h = headH + items.size() * hRowH + Math.round(8 * dp);
            setMeasuredDimension(baseW, h);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (items.isEmpty()) return super.onTouchEvent(e);
        if (e.getAction() == MotionEvent.ACTION_DOWN) return true;
        if (e.getAction() == MotionEvent.ACTION_UP) {
            int hit = -1;
            if (isDenseVertical()) {
                if (vSlotW > 0f && e.getX() >= vChartLeft) {
                    int idx = (int) ((e.getX() - vChartLeft) / vSlotW);
                    if (idx >= 0 && idx < items.size()) hit = idx;
                }
            } else if (hRowH > 0) {
                int headH = (metric.isHeadroom() || metric == TuningBaseline.HistoryMetric.LOCK)
                        ? Math.round(20 * dp) : Math.round(8 * dp);
                int idx = (int) ((e.getY() - headH) / hRowH);
                if (idx >= 0 && idx < items.size()) hit = idx;
            }
            if (hit >= 0) {
                selectedIndex = hit;
                invalidate();
                if (listener != null) listener.onSelect(hit);
                return true;
            }
        }
        return super.onTouchEvent(e);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (items.isEmpty()) {
            subPaint.setTextAlign(Paint.Align.CENTER);
            subPaint.setColor(COL_SUB);
            canvas.drawText("No saved runs yet (play >= 10s of 3D gameplay)", w * 0.5f, h * 0.54f, subPaint);
            subPaint.setTextAlign(Paint.Align.LEFT);
            return;
        }

        if (isDenseVertical()) {
            drawDenseVertical(canvas, w, h);
        } else if (metric == TuningBaseline.HistoryMetric.OVERALL) {
            drawCompactHorizontalOverall(canvas, w);
        } else {
            drawDrillDownHorizontal(canvas, w);
        }
    }

    // ---- Mode A: Dense Chronological Vertical Stacked Chart (Overall, N > 5) ----
    private void drawDenseVertical(Canvas canvas, int w, int h) {
        float yAxisW = 28 * dp;
        float padR = 8 * dp;
        float chartLeft = yAxisW;
        float chartRight = w - padR;
        float chartSpan = Math.max(40 * dp, chartRight - chartLeft);

        float plotBottom = h - 22 * dp;
        // Reserve ~30% headroom above the 100 gridline for Top-3 staggered leader-line callouts
        float calloutHeadroom = h * 0.30f;
        float plotTop = Math.max(58 * dp, calloutHeadroom);
        float plotH = Math.max(60 * dp, plotBottom - plotTop);

        // Faint dot-matrix background across plot area
        fillPaint.setShader(null);
        fillPaint.setColor(COL_DOT_MATRIX);
        float dotStep = 14 * dp;
        for (float gx = chartLeft + 6 * dp; gx < chartRight; gx += dotStep) {
            for (float gy = plotTop + 6 * dp; gy < plotBottom; gy += dotStep) {
                canvas.drawCircle(gx, gy, 0.9f * dp, fillPaint);
            }
        }

        // Horizontal gridlines & Y-axis labels (0, 25, 50, 75, 100)
        subPaint.setTextAlign(Paint.Align.RIGHT);
        subPaint.setColor(COL_DIM);
        for (int v = 0; v <= 100; v += 25) {
            float gy = plotBottom - plotH * (v / 100f);
            canvas.drawLine(chartLeft, gy, chartRight, gy, gridPaint);
            canvas.drawText(String.valueOf(v), chartLeft - 4 * dp, gy + 3 * dp, subPaint);
        }
        subPaint.setTextAlign(Paint.Align.LEFT);

        // Identify Top-3 highest-scoring indices
        int[] top3 = TuningBaseline.topIndices(items, TuningBaseline.HistoryMetric.OVERALL, 3);
        int top1Idx = top3.length > 0 ? top3[0] : -1;
        int top2Idx = top3.length > 1 ? top3[1] : -1;
        int top3Idx = top3.length > 2 ? top3[2] : -1;

        int n = items.size();
        float slotW = chartSpan / n;
        vChartLeft = chartLeft;
        vSlotW = slotW;
        float barW = Math.max(8 * dp, Math.min(26 * dp, slotW * 0.68f));
        float r = Math.min(4 * dp, barW * 0.28f);

        float[] barCenterX = new float[n];
        float[] barTopY = new float[n];

        for (int i = 0; i < n; i++) {
            TuningBaseline.ComboStats c = items.get(i);
            float cx = chartLeft + (i + 0.5f) * slotW;
            float bl = cx - barW * 0.5f;
            float br = cx + barW * 0.5f;
            barCenterX[i] = cx;

            boolean isSel = (i == selectedIndex);
            boolean isTop = (i == top1Idx || i == top2Idx || i == top3Idx);
            int barAlpha = (isSel || isTop) ? 255 : 191;   // ~0.75 alpha for non-focus bars

            // Vertical translucent spotlight behind selected bar
            if (isSel) {
                fillPaint.setShader(null);
                fillPaint.setColor(COL_SPOTLIGHT);
                rect.set(cx - slotW * 0.48f, plotTop, cx + slotW * 0.48f, plotBottom);
                canvas.drawRect(rect, fillPaint);
            }

            // Recessed 0..100 capacity track
            fillPaint.setShader(null);
            fillPaint.setColor(COL_TRACK_BG);
            rect.set(bl, plotTop, br, plotBottom);
            canvas.drawRoundRect(rect, r, r, fillPaint);
            strokePaint.setColor(COL_TRACK_STROKE);
            strokePaint.setStrokeWidth(Math.max(1f, 0.8f * dp));
            canvas.drawRoundRect(rect, r, r, strokePaint);

            float lockPts = TuningBaseline.lockScore(c.avgLock);
            float hrPts = TuningBaseline.hrScore(c.avgHeadroomP90Ms);
            float totalPts = Math.min(100f, lockPts + hrPts);

            float lockH = plotH * (lockPts / 100f);
            float hrH = plotH * (hrPts / 100f);
            float lockTop = plotBottom - lockH;
            float totalTop = plotBottom - plotH * (totalPts / 100f);
            barTopY[i] = totalTop;

            // Bottom segment: Lock score vertical gradient (#173FBA -> #38BDF8)
            if (lockH >= 1f) {
                fillPaint.setShader(new LinearGradient(0, plotBottom, 0, lockTop,
                        withAlpha(COL_LOCK_LO, barAlpha), withAlpha(COL_LOCK_HI, barAlpha), Shader.TileMode.CLAMP));
                rect.set(bl, lockTop, br, plotBottom);
                canvas.drawRoundRect(rect, r, r, fillPaint);
            }

            // Top stacked segment: Headroom score vertical gradient (mint >= 0, amber < 0)
            boolean hrPos = Float.isNaN(c.avgHeadroomP90Ms) || c.avgHeadroomP90Ms >= 0f;
            if (hrH >= 1f) {
                int lo = withAlpha(hrPos ? COL_HR_POS_LO : COL_HR_NEG_LO, barAlpha);
                int hi = withAlpha(hrPos ? COL_HR_POS_HI : COL_HR_NEG_HI, barAlpha);
                fillPaint.setShader(new LinearGradient(0, lockTop, 0, totalTop, lo, hi, Shader.TileMode.CLAMP));
                rect.set(bl, totalTop, br, lockTop + Math.min(r * 0.5f, 1.5f * dp));
                canvas.drawRoundRect(rect, r, r, fillPaint);

                // 1dp bright specular top cap
                fillPaint.setShader(null);
                fillPaint.setColor(withAlpha(hrPos ? COL_HR_POS_CAP : COL_HR_NEG_CAP, barAlpha));
                canvas.drawRect(bl + 1f, totalTop, br - 1f, totalTop + Math.max(1f, dp), fillPaint);
            }
            fillPaint.setShader(null);

            // Subtle glow/outline on #1 and crisp white outline + cyan ▲ on selected bar
            if (i == top1Idx && !isSel) {
                strokePaint.setColor(0xCC6EE7B7);
                strokePaint.setStrokeWidth(Math.max(1f, 1.2f * dp));
                rect.set(bl, totalTop, br, plotBottom);
                canvas.drawRoundRect(rect, r, r, strokePaint);
            }
            if (isSel) {
                strokePaint.setColor(0xFFFFFFFF);
                strokePaint.setStrokeWidth(Math.max(1.2f, 1.5f * dp));
                rect.set(bl, totalTop, br, plotBottom);
                canvas.drawRoundRect(rect, r, r, strokePaint);

                // Cyan ▲ indicator below x-axis
                subPaint.setTextAlign(Paint.Align.CENTER);
                subPaint.setColor(COL_TOP2);
                canvas.drawText("▲", cx, plotBottom + 11 * dp, subPaint);
                subPaint.setTextAlign(Paint.Align.LEFT);
            }
        }

        // Chronological axis hints: ← OLDER ... NEWER →
        subPaint.setColor(COL_DIM);
        subPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("← OLDER", chartLeft, h - 4 * dp, subPaint);
        subPaint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText("NEWER →", chartRight, h - 4 * dp, subPaint);
        subPaint.setTextAlign(Paint.Align.LEFT);

        // Top-3 staggered orthogonal leader-line callouts in reserved headroom
        drawTop3Callouts(canvas, top3, barCenterX, barTopY, chartLeft, chartRight, plotTop);
    }

    private void drawTop3Callouts(Canvas canvas, int[] top3, float[] barCx, float[] barTopY,
                                  float leftBound, float rightBound, float plotTop) {
        if (top3.length == 0) return;
        float tagH = 18 * dp;
        float tier1Y = 6 * dp;                          // upper tier for #1
        float tier2Y = Math.max(tier1Y + tagH + 5 * dp, plotTop - tagH - 12 * dp);   // lower tier for #2 / #3
        int[] rankColors = {COL_TOP1, COL_TOP2, COL_TOP3};

        // Compute tag boxes: #1 on upper tier; #2 & #3 on lower tier sorted left-to-right so they never collide
        int count = top3.length;
        float[] tagX = new float[count];
        float[] tagY = new float[count];
        float[] tagW = new float[count];
        String[] labels = new String[count];

        for (int r = 0; r < count; r++) {
            TuningBaseline.ComboStats c = items.get(top3[r]);
            String drv = c.driverTag.isEmpty() ? c.appVersion : c.driverTag;
            if (drv.length() > 12) drv = drv.substring(0, 11) + "…";
            float score = TuningBaseline.overallScore(c.avgLock, c.avgHeadroomP90Ms);
            labels[r] = "#" + (r + 1) + " " + drv + " " + String.format(Locale.ROOT, "%.0f", score);
            tagW[r] = Math.min((rightBound - leftBound) * 0.46f, badgePaint.measureText(labels[r]) + 14 * dp);
            tagY[r] = (r == 0) ? tier1Y : tier2Y;
            tagX[r] = Math.max(leftBound, Math.min(rightBound - tagW[r], barCx[top3[r]] - tagW[r] * 0.5f));
        }

        // Prevent horizontal overlap between #2 and #3 on the lower tier
        if (count >= 3) {
            int leftR = barCx[top3[1]] <= barCx[top3[2]] ? 1 : 2;
            int rightR = leftR == 1 ? 2 : 1;
            float gap = 5 * dp;
            if (tagX[leftR] + tagW[leftR] + gap > tagX[rightR]) {
                float mid = (tagX[leftR] + tagW[leftR] + tagX[rightR]) * 0.5f;
                tagX[leftR] = Math.max(leftBound, mid - gap * 0.5f - tagW[leftR]);
                tagX[rightR] = Math.min(rightBound - tagW[rightR], tagX[leftR] + tagW[leftR] + gap);
                if (tagX[rightR] + tagW[rightR] > rightBound) {
                    tagX[rightR] = rightBound - tagW[rightR];
                    tagX[leftR] = Math.max(leftBound, tagX[rightR] - gap - tagW[leftR]);
                }
            }
        }

        // Draw orthogonal elbow leader lines + bullseye peak dots + dark-glass tags
        for (int r = count - 1; r >= 0; r--) {
            int idx = top3[r];
            int col = rankColors[r];
            float px = barCx[idx];
            float py = barTopY[idx];
            float tx = tagX[r] + tagW[r] * 0.5f;
            float ty = tagY[r] + tagH;
            float elbowY = ty + (r == 0 ? 5 * dp : 4 * dp);
            if (elbowY > py - 3 * dp) elbowY = (ty + py) * 0.5f;

            // Glow underlay
            glowPaint.setColor(withAlpha(col, 64));
            drawElbow(canvas, px, py, elbowY, tx, ty, glowPaint);
            // Crisp leader line
            linePaint.setColor(col);
            drawElbow(canvas, px, py, elbowY, tx, ty, linePaint);

            // Bullseye peak dot on bar top
            fillPaint.setShader(null);
            fillPaint.setColor(withAlpha(col, 90));
            canvas.drawCircle(px, py, 3.6f * dp, fillPaint);
            fillPaint.setColor(col);
            canvas.drawCircle(px, py, 2.0f * dp, fillPaint);
            fillPaint.setColor(0xFFFFFFFF);
            canvas.drawCircle(px, py, 0.9f * dp, fillPaint);

            // Dark-glass tag with left accent stripe
            rect.set(tagX[r], tagY[r], tagX[r] + tagW[r], tagY[r] + tagH);
            fillPaint.setColor(COL_TAG_BG);
            canvas.drawRoundRect(rect, 4 * dp, 4 * dp, fillPaint);
            strokePaint.setColor(withAlpha(col, 140));
            strokePaint.setStrokeWidth(Math.max(1f, 0.9f * dp));
            canvas.drawRoundRect(rect, 4 * dp, 4 * dp, strokePaint);
            fillPaint.setColor(col);
            rect.set(tagX[r], tagY[r] + 2 * dp, tagX[r] + 2.5f * dp, tagY[r] + tagH - 2 * dp);
            canvas.drawRoundRect(rect, 1.5f * dp, 1.5f * dp, fillPaint);

            badgePaint.setColor(COL_TEXT);
            String clipped = ellipsize(labels[r], badgePaint, tagW[r] - 9 * dp);
            canvas.drawText(clipped, tagX[r] + 5.5f * dp, tagY[r] + tagH - 5 * dp, badgePaint);
        }
    }

    private static void drawElbow(Canvas canvas, float px, float py, float elbowY, float tx, float ty, Paint p) {
        canvas.drawLine(px, py, px, elbowY, p);
        canvas.drawLine(px, elbowY, tx, elbowY, p);
        canvas.drawLine(tx, elbowY, tx, ty, p);
    }

    // ---- Mode B: Compact Horizontal Stacked Bars (Overall, N <= 5) ----
    private void drawCompactHorizontalOverall(Canvas canvas, int w) {
        float pad = 8 * dp;
        float barLeft = pad + 4 * dp;
        float barRight = w - pad - 4 * dp;
        float barSpan = Math.max(40 * dp, barRight - barLeft);
        float topOff = 6 * dp;

        for (int i = 0; i < items.size(); i++) {
            TuningBaseline.ComboStats c = items.get(i);
            String key = TuningBaseline.comboKey(c.appVersion, c.driverTag);
            boolean isSel = (i == selectedIndex);
            boolean isActive = !activeComboKey.isEmpty() && activeComboKey.equals(key);
            boolean isPinned = !pinnedComboKey.isEmpty() && pinnedComboKey.equals(key);
            boolean isBest = (i == 0 && items.size() > 1);

            float y0 = topOff + i * hRowH;
            float y1 = y0 + hRowH - 5 * dp;

            // Card highlight for selected / active / pinned
            rect.set(pad * 0.4f, y0, w - pad * 0.4f, y1);
            if (isSel || isActive) {
                fillPaint.setShader(null);
                fillPaint.setColor(isSel ? 0x2238BDF8 : 0x1638BDF8);
                canvas.drawRoundRect(rect, 7 * dp, 7 * dp, fillPaint);
                strokePaint.setColor(isSel ? COL_TOP2 : 0x5538BDF8);
                strokePaint.setStrokeWidth(Math.max(1f, dp));
                canvas.drawRoundRect(rect, 7 * dp, 7 * dp, strokePaint);
            } else if (isPinned) {
                strokePaint.setColor(COL_PIN);
                strokePaint.setStrokeWidth(Math.max(1f, dp));
                canvas.drawRoundRect(rect, 7 * dp, 7 * dp, strokePaint);
            }

            float lockPts = TuningBaseline.lockScore(c.avgLock);
            float hrPts = TuningBaseline.hrScore(c.avgHeadroomP90Ms);
            float totalPts = Math.min(100f, lockPts + hrPts);

            // Line 1: bold driver_tag + [BEST]/[ACTIVE]/[PIN] + right-aligned monospace score
            String scoreStr = String.format(Locale.ROOT, "%.1f", totalPts);
            valPaint.setColor(totalPts >= 75f ? COL_TOP1 : totalPts >= 45f ? COL_TOP2 : COL_HR_NEG_HI);
            canvas.drawText(scoreStr, barRight, y0 + 15 * dp, valPaint);
            float scoreW = valPaint.measureText(scoreStr) + 8 * dp;

            StringBuilder badges = new StringBuilder();
            if (isBest) badges.append(" [BEST]");
            if (isActive) badges.append(" [ACTIVE]");
            if (isPinned) badges.append(" [PIN]");
            String badgeStr = badges.toString();
            float badgeW = badgeStr.isEmpty() ? 0f : badgePaint.measureText(badgeStr) + 4 * dp;

            String drv = c.driverTag.isEmpty() ? "(unknown)" : c.driverTag;
            String clippedDrv = ellipsize(drv, titlePaint, Math.max(40 * dp, barSpan - scoreW - badgeW));
            canvas.drawText(clippedDrv, barLeft, y0 + 15 * dp, titlePaint);
            if (!badgeStr.isEmpty()) {
                badgePaint.setColor(isBest ? COL_TOP1 : isPinned ? COL_PIN : COL_TOP2);
                canvas.drawText(badgeStr, barLeft + titlePaint.measureText(clippedDrv) + 2 * dp, y0 + 15 * dp, badgePaint);
            }

            // Line 2: app_version · Lock · p90 · M · runs · frames
            String sub = (c.appVersion.isEmpty() ? "" : c.appVersion + " · ")
                    + String.format(Locale.ROOT, "Lock %.1f%% · p90 %+.1fms · M%.0f · %dr · %s",
                    c.avgLock, c.avgHeadroomP90Ms, c.avgMargin, c.runs, fmtFrames(c.activeFrames));
            subPaint.setColor(COL_SUB);
            canvas.drawText(ellipsize(sub, subPaint, barSpan), barLeft, y0 + 29 * dp, subPaint);

            // Stacked horizontal bar (Lock 0..60 + HR 0..40)
            float barTop = y0 + 36 * dp;
            float barBot = barTop + 12 * dp;
            float r = 4 * dp;
            fillPaint.setShader(null);
            fillPaint.setColor(COL_TRACK_BG);
            rect.set(barLeft, barTop, barRight, barBot);
            canvas.drawRoundRect(rect, r, r, fillPaint);
            strokePaint.setColor(COL_TRACK_STROKE);
            strokePaint.setStrokeWidth(Math.max(1f, 0.8f * dp));
            canvas.drawRoundRect(rect, r, r, strokePaint);

            float lockW = barSpan * (lockPts / 100f);
            float hrW = barSpan * (hrPts / 100f);
            if (lockW >= 1f) {
                fillPaint.setShader(new LinearGradient(barLeft, 0, barLeft + lockW, 0, COL_LOCK_LO, COL_LOCK_HI, Shader.TileMode.CLAMP));
                rect.set(barLeft, barTop, barLeft + lockW, barBot);
                canvas.drawRoundRect(rect, r, r, fillPaint);
            }
            if (hrW >= 1f) {
                boolean hrPos = Float.isNaN(c.avgHeadroomP90Ms) || c.avgHeadroomP90Ms >= 0f;
                int lo = hrPos ? COL_HR_POS_LO : COL_HR_NEG_LO;
                int hi = hrPos ? COL_HR_POS_HI : COL_HR_NEG_HI;
                float hrL = barLeft + lockW;
                float hrR = Math.min(barRight, hrL + hrW);
                fillPaint.setShader(new LinearGradient(hrL, 0, hrR, 0, lo, hi, Shader.TileMode.CLAMP));
                rect.set(hrL, barTop, hrR, barBot);
                canvas.drawRoundRect(rect, r, r, fillPaint);
            }
            fillPaint.setShader(null);
        }
    }

    // ---- Mode C: Drill-Down Metric Tabs (p90 HR, p50 HR, LOCK %, Margin) ----
    private void drawDrillDownHorizontal(Canvas canvas, int w) {
        float pad = 8 * dp;
        float barLeft = pad + 4 * dp;
        float valW = 66 * dp;
        float barRight = Math.max(barLeft + 40 * dp, w - pad - valW - 6 * dp);
        float barSpan = barRight - barLeft;
        float topOff = (metric.isHeadroom() || metric == TuningBaseline.HistoryMetric.LOCK) ? 20 * dp : 8 * dp;

        float minVal = 0f, maxVal = 100f;
        if (metric.isHeadroom()) {
            minVal = -2f; maxVal = 2f;
            for (TuningBaseline.ComboStats c : items) {
                float v = metric.valueOf(c);
                if (!Float.isNaN(v)) { minVal = Math.min(minVal, v); maxVal = Math.max(maxVal, v); }
                List<TuningBaseline.RunEntry> runs = runsByCombo.get(TuningBaseline.comboKey(c.appVersion, c.driverTag));
                if (runs != null) {
                    for (TuningBaseline.RunEntry re : runs) {
                        float rv = metric.valueOfRun(re);
                        if (!Float.isNaN(rv)) { minVal = Math.min(minVal, rv); maxVal = Math.max(maxVal, rv); }
                    }
                }
            }
            minVal = Math.min(-1f, minVal * 1.15f);
            maxVal = Math.max(1f, maxVal * 1.15f);
        } else if (metric == TuningBaseline.HistoryMetric.LOCK) {
            minVal = 70f; maxVal = 100f;
        } else if (metric == TuningBaseline.HistoryMetric.MARGIN) {
            float mx = 30f;
            for (TuningBaseline.ComboStats c : items) {
                float v = metric.valueOf(c);
                if (!Float.isNaN(v) && v > mx) mx = v;
            }
            maxVal = Math.max(30f, (float) (Math.ceil(mx / 5.0) * 5.0));
        }

        float refX = metric.isHeadroom()
                ? barLeft + barSpan * ((0f - minVal) / (maxVal - minVal))
                : metric == TuningBaseline.HistoryMetric.LOCK
                ? barLeft + barSpan * ((95f - minVal) / (maxVal - minVal))
                : barLeft;

        // Reference axis header label
        if (metric.isHeadroom()) {
            subPaint.setTextAlign(Paint.Align.CENTER);
            subPaint.setColor(COL_SUB);
            canvas.drawText("0.0 ms", refX, 13 * dp, subPaint);
            subPaint.setTextAlign(Paint.Align.LEFT);
        } else if (metric == TuningBaseline.HistoryMetric.LOCK) {
            subPaint.setTextAlign(Paint.Align.CENTER);
            subPaint.setColor(COL_TOP2);
            canvas.drawText("95%", refX, 13 * dp, subPaint);
            subPaint.setTextAlign(Paint.Align.LEFT);
        }

        for (int i = 0; i < items.size(); i++) {
            TuningBaseline.ComboStats c = items.get(i);
            String key = TuningBaseline.comboKey(c.appVersion, c.driverTag);
            boolean isSel = (i == selectedIndex);
            boolean isActive = !activeComboKey.isEmpty() && activeComboKey.equals(key);
            boolean isPinned = !pinnedComboKey.isEmpty() && pinnedComboKey.equals(key);

            float y0 = topOff + i * hRowH;
            float y1 = y0 + hRowH - 5 * dp;

            if (isSel || isActive) {
                fillPaint.setShader(null);
                fillPaint.setColor(isSel ? 0x2238BDF8 : 0x1638BDF8);
                rect.set(pad * 0.4f, y0, w - pad * 0.4f, y1);
                canvas.drawRoundRect(rect, 6 * dp, 6 * dp, fillPaint);
            }
            if (isPinned) {
                strokePaint.setColor(COL_PIN);
                strokePaint.setStrokeWidth(Math.max(1f, dp));
                rect.set(pad * 0.4f, y0, w - pad * 0.4f, y1);
                canvas.drawRoundRect(rect, 6 * dp, 6 * dp, strokePaint);
            }

            // Title + badges
            String title = TuningBaseline.formatTagPair(c.appVersion, c.driverTag);
            if (title.isEmpty()) title = "(unknown)";
            StringBuilder badges = new StringBuilder();
            if (isActive) badges.append(" [ACTIVE]");
            if (isPinned) badges.append(" [PIN]");
            String badgeStr = badges.toString();
            float maxTW = Math.max(40 * dp, (w - pad * 2) - (badgeStr.isEmpty() ? 0f : badgePaint.measureText(badgeStr) + 6 * dp));
            String clipped = ellipsize(title, titlePaint, maxTW);
            canvas.drawText(clipped, barLeft, y0 + 14 * dp, titlePaint);
            if (!badgeStr.isEmpty()) {
                badgePaint.setColor(isPinned ? COL_PIN : COL_TOP2);
                canvas.drawText(badgeStr, barLeft + titlePaint.measureText(clipped) + 2 * dp, y0 + 14 * dp, badgePaint);
            }

            // Recessed track
            float barTop = y0 + 21 * dp;
            float barBot = barTop + 12 * dp;
            float barMidY = (barTop + barBot) * 0.5f;
            float r = 4 * dp;
            fillPaint.setShader(null);
            fillPaint.setColor(COL_TRACK_BG);
            rect.set(barLeft, barTop, barRight, barBot);
            canvas.drawRoundRect(rect, r, r, fillPaint);

            float v = metric.valueOf(c);
            int valCol = drillColor(metric, v);
            if (!Float.isNaN(v)) {
                float vx = mapX(v, minVal, maxVal, barLeft, barRight);
                if (metric.isHeadroom()) {
                    float l = Math.min(refX, vx), rr = Math.max(refX, vx);
                    if (rr - l < 2 * dp) rr = Math.min(barRight, l + 2 * dp);
                    int lo = v >= 0f ? COL_HR_POS_LO : 0xFF991B1B;
                    int hi = v >= 0f ? COL_HR_POS_HI : COL_HR_NEG_HI;
                    fillPaint.setShader(new LinearGradient(l, 0, rr, 0, lo, hi, Shader.TileMode.CLAMP));
                    rect.set(l, barTop, rr, barBot);
                } else {
                    float rr = Math.max(barLeft + 2 * dp, vx);
                    int lo = metric == TuningBaseline.HistoryMetric.LOCK ? COL_LOCK_LO : COL_HR_POS_LO;
                    int hi = metric == TuningBaseline.HistoryMetric.LOCK ? COL_LOCK_HI : COL_HR_POS_HI;
                    fillPaint.setShader(new LinearGradient(barLeft, 0, rr, 0, lo, hi, Shader.TileMode.CLAMP));
                    rect.set(barLeft, barTop, rr, barBot);
                }
                canvas.drawRoundRect(rect, r, r, fillPaint);
                fillPaint.setShader(null);
            }

            // Overlay translucent white dots for individual run spread when combo has > 1 run
            List<TuningBaseline.RunEntry> runs = runsByCombo.get(key);
            if (runs != null && runs.size() > 1) {
                fillPaint.setShader(null);
                fillPaint.setColor(COL_RUN_DOT);
                for (TuningBaseline.RunEntry re : runs) {
                    float rv = metric.valueOfRun(re);
                    if (!Float.isNaN(rv)) {
                        float rx = mapX(rv, minVal, maxVal, barLeft, barRight);
                        canvas.drawCircle(rx, barMidY, 2.2f * dp, fillPaint);
                    }
                }
            }

            valPaint.setColor(valCol);
            canvas.drawText(metric.formatValue(v), w - pad, barBot - 1 * dp, valPaint);

            subPaint.setColor(COL_SUB);
            String sub = c.runs + (c.runs == 1 ? " run · " : " runs · ") + fmtFrames(c.activeFrames);
            canvas.drawText(sub, barLeft, y1 - 5 * dp, subPaint);
        }

        // Draw vertical reference line over bars
        float axisBot = topOff + items.size() * hRowH - 5 * dp;
        if (metric.isHeadroom()) {
            linePaint.setColor(COL_AXIS);
            canvas.drawLine(refX, topOff, refX, axisBot, linePaint);
        } else if (metric == TuningBaseline.HistoryMetric.LOCK) {
            canvas.drawLine(refX, topOff, refX, axisBot, dashPaint);
        }
    }

    private static float mapX(float v, float min, float max, float left, float right) {
        if (max <= min) return left;
        float t = Math.max(0f, Math.min(1f, (v - min) / (max - min)));
        return left + (right - left) * t;
    }

    private static int drillColor(TuningBaseline.HistoryMetric m, float v) {
        if (Float.isNaN(v)) return COL_DIM;
        switch (m) {
            case LOCK: return v >= 99f ? COL_TOP1 : v >= 95f ? COL_HR_NEG_HI : COL_RED;
            case HR_P90:
            case HR_P50: return v >= 2f ? COL_TOP1 : v >= 0f ? COL_HR_NEG_HI : COL_RED;
            case MARGIN: return v >= 25f ? COL_TOP1 : v >= 10f ? COL_HR_NEG_HI : COL_RED;
            default: return COL_TEXT;
        }
    }

    private static int withAlpha(int argb, int alpha) {
        return (argb & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private static String fmtFrames(long f) {
        if (f >= 1000L) return String.format(Locale.ROOT, "%.1fk f", f / 1000.0);
        return f + "f";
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
