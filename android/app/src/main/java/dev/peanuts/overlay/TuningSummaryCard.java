package dev.peanuts.overlay;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * Compact Pause-Screen "Session Summary" card shown when Tuning HUD is enabled.
 * Snapshots only active 3D gameplay frames (pause idle time never dilutes averages)
 * and provides History, Pin Baseline, and Copy actions.
 */
public final class TuningSummaryCard extends LinearLayout {
    private static final int BG_CARD = 0xF00E1116;      // #0E1116 @ 94% opacity
    private static final int BG_BTN = 0xFF1A1F29;
    private static final int BG_BTN_PIN = 0xFF3A2A0A;
    private static final int BORDER = 0x29FFFFFF;
    private static final int BORDER_PIN = 0x80F59E0B;

    private static final int COL_LABEL = 0xFF9CA3AF;
    private static final int COL_VALUE = 0xFFF3F4F6;
    private static final int COL_DIM = 0xFF6B7280;
    private static final int COL_GREEN = 0xFF4CAF50;
    private static final int COL_AMBER = 0xFFF59E0B;
    private static final int COL_RED = 0xFFF44336;

    private final float dp;
    private final TextView headerLeft;
    private final TextView headerRight;
    private final TextView bodyText;
    private final TextView footerText;
    private final TextView historyBtn;
    private final TextView pinBtn;
    private final TextView copyBtn;

    private TuningHud boundHud;
    private TuningBaseline.SessionSnapshot lastSnap;

    public TuningSummaryCard(Context c) {
        super(c);
        this.dp = c.getResources().getDisplayMetrics().density;
        setOrientation(VERTICAL);
        setClickable(true);   // swallow taps on the card so they don't unpause the game
        setBackground(makeBg(BG_CARD, BORDER, 12 * dp));
        int padH = Math.round(14 * dp), padV = Math.round(11 * dp);
        setPadding(padH, padV, padH, padV);

        // Header: <app_version> · <driver_tag>   |   <duration> · <active_frames>f
        LinearLayout header = new LinearLayout(c);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        headerLeft = makeMono(c, 11f, true, COL_VALUE);
        headerRight = makeMono(c, 10f, false, COL_LABEL);
        header.addView(headerLeft, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        LayoutParams hrLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        hrLp.leftMargin = Math.round(10 * dp);
        header.addView(headerRight, hrLp);
        addView(header, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // Metrics body
        bodyText = makeMono(c, 10.5f, false, COL_VALUE);
        bodyText.setLineSpacing(Math.round(3 * dp), 1f);
        LayoutParams bodyLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = Math.round(7 * dp);
        addView(bodyText, bodyLp);

        // Footer: vs <baseline app_version> · <baseline driver_tag> [Pinned]
        footerText = makeMono(c, 9.5f, false, COL_DIM);
        LayoutParams footLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        footLp.topMargin = Math.round(6 * dp);
        addView(footerText, footLp);

        // Actions: History | Pin Baseline | Copy
        LinearLayout actions = new LinearLayout(c);
        actions.setOrientation(HORIZONTAL);
        actions.setGravity(Gravity.START);
        LayoutParams actLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        actLp.topMargin = Math.round(8 * dp);

        historyBtn = makeBtn(c, "History");
        historyBtn.setOnClickListener(v -> {
            if (boundHud != null) boundHud.openHistory();
        });

        pinBtn = makeBtn(c, "Pin Baseline");
        pinBtn.setOnClickListener(v -> {
            if (boundHud != null) {
                boundHud.togglePinBaseline();
                bind(boundHud);
            }
        });

        copyBtn = makeBtn(c, "Copy");
        copyBtn.setOnClickListener(v -> copySummary());

        actions.addView(historyBtn);
        LayoutParams gapLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        gapLp.leftMargin = Math.round(6 * dp);
        actions.addView(pinBtn, gapLp);
        LayoutParams gapLp2 = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        gapLp2.leftMargin = Math.round(6 * dp);
        actions.addView(copyBtn, gapLp2);
        addView(actions, actLp);
    }

    /** Snapshot active gameplay metrics from TuningHud right as the pause screen opens. */
    public void bind(TuningHud hud) {
        this.boundHud = hud;
        if (hud == null) {
            setVisibility(GONE);
            return;
        }
        TuningBaseline.SessionSnapshot s = hud.snapshotSession();
        this.lastSnap = s;
        copyBtn.setText("Copy");

        String tag = TuningBaseline.formatTagPair(s.appVersion, s.driverTag);
        headerLeft.setText(tag.isEmpty() ? "Session Summary" : tag);
        headerRight.setText(TuningBaseline.formatDuration(s.activeSec) + " · " + s.activeFrames + "f");

        SpannableStringBuilder sb = new SpannableStringBuilder();
        if (s.samples <= 0) {
            put(sb, "No active 3D gameplay frames yet.", COL_DIM);
        } else {
            // Line 1: LOCK % (+Δ) · Avg FPS (1%L)
            put(sb, "LOCK    ", COL_LABEL);
            put(sb, fmt("%.1f%%", s.avgLock), s.avgLock >= 99f ? COL_GREEN : s.avgLock >= 95f ? COL_AMBER : COL_RED);
            putDelta(sb, s.deltaLock, "%.1f", TuningBaseline.LOCK_NOISE);
            if (!Float.isNaN(s.avgFps)) {
                put(sb, " · ", COL_DIM);
                put(sb, fmt("%.1f", s.avgFps), COL_VALUE);
                put(sb, " FPS", COL_LABEL);
                if (!Float.isNaN(s.avgLow1Fps)) {
                    put(sb, fmt(" (1%%L %.0f)", s.avgLow1Fps), COL_LABEL);
                }
            }
            sb.append('\n');

            // Line 2: HR p50 (+Δ) / p90 (+Δ) ms
            put(sb, "HR      ", COL_LABEL);
            if (!Float.isNaN(s.avgHeadroomP50Ms)) {
                put(sb, "p50 ", COL_LABEL);
                put(sb, fmt("%+.1f", s.avgHeadroomP50Ms), hrColor(s.avgHeadroomP50Ms));
                putDelta(sb, s.deltaHeadroomP50Ms, "%.1f", TuningBaseline.HEADROOM_NOISE);
                put(sb, " / ", COL_DIM);
            }
            put(sb, "p90 ", COL_LABEL);
            put(sb, fmt("%+.1f ms", s.avgHeadroomP90Ms), hrColor(s.avgHeadroomP90Ms));
            putDelta(sb, s.deltaHeadroomP90Ms, "%.1f", TuningBaseline.HEADROOM_NOISE);
            sb.append('\n');

            // Line 3: Margin (+Δ)
            put(sb, "Margin  ", COL_LABEL);
            put(sb, fmt("%.0f", s.avgMargin), s.avgMargin >= 25f ? COL_GREEN : s.avgMargin >= 10f ? COL_AMBER : COL_RED);
            putDelta(sb, s.deltaMargin, "%.0f", TuningBaseline.MARGIN_NOISE);
            sb.append('\n');

            // Line 4: Avg Frame / GPU ms
            put(sb, "Frame   ", COL_LABEL);
            put(sb, !Float.isNaN(s.avgFrameMs) ? fmt("%.1f ms", s.avgFrameMs) : "--", COL_VALUE);
            if (!Float.isNaN(s.avgGpuP50Ms) && !Float.isNaN(s.avgGpuP90Ms)) {
                put(sb, " · GPU ", COL_LABEL);
                put(sb, fmt("%.1f/%.1f ms", s.avgGpuP50Ms, s.avgGpuP90Ms), COL_VALUE);
            }

            // Line 5 (optional): Power W & Max Temp °C
            boolean hasPwr = !Float.isNaN(s.avgPowerW);
            boolean hasTemp = s.maxTempC > -100;
            if (hasPwr || hasTemp) {
                sb.append('\n');
                put(sb, "Thermal ", COL_LABEL);
                if (hasPwr) put(sb, fmt("%.1f W", s.avgPowerW), COL_VALUE);
                if (hasPwr && hasTemp) put(sb, " · ", COL_DIM);
                if (hasTemp) put(sb, "Max " + s.maxTempC + "°C", s.maxTempC >= SocTemp.HOT ? COL_RED : s.maxTempC >= 70 ? COL_AMBER : COL_VALUE);
            }

            // Line 6 (only when Latency HUD toggle is enabled): Avg Latency ms
            if (s.latencyEnabled) {
                sb.append('\n');
                put(sb, "Latency ", COL_LABEL);
                put(sb, FrameStats.latencyText(s.avgLatencyMs), COL_VALUE);
            }
        }
        bodyText.setText(sb);

        // Footer
        SpannableStringBuilder fb = new SpannableStringBuilder();
        if (s.baseline != null) {
            String prevTag = TuningBaseline.formatTagPair(s.baseline.appVersion, s.baseline.driverTag);
            put(fb, "vs " + (prevTag.isEmpty() ? "previous run" : prevTag), COL_DIM);
            if (s.pinned) {
                put(fb, "  [Pinned]", COL_AMBER);
            }
        } else {
            put(fb, "No baseline yet", COL_DIM);
        }
        footerText.setText(fb);

        // Pin button styling
        pinBtn.setText(s.pinned ? "Baseline Pinned" : "Pin Baseline");
        pinBtn.setTextColor(s.pinned ? COL_AMBER : COL_VALUE);
        pinBtn.setBackground(makeBg(s.pinned ? BG_BTN_PIN : BG_BTN, s.pinned ? BORDER_PIN : BORDER, 6 * dp));
    }

    private void copySummary() {
        if (lastSnap == null) return;
        String text = TuningBaseline.formatSummaryMarkdown(lastSnap);
        ClipboardManager cm = (ClipboardManager) getContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("Peanuts Tuning Summary", text));
            copyBtn.setText("Copied!");
        }
    }

    private static int hrColor(float hr) {
        return hr >= 2.0f ? COL_GREEN : hr >= 0f ? COL_AMBER : COL_RED;
    }

    private static void putDelta(SpannableStringBuilder sb, float delta, String numFmt, float noise) {
        if (Float.isNaN(delta)) return;
        int cls = TuningBaseline.classifyDelta(delta, noise);
        int col = cls == TuningBaseline.DELTA_GAIN ? COL_GREEN
                : cls == TuningBaseline.DELTA_REGRESS ? COL_RED : COL_DIM;
        String signFmt = numFmt.startsWith("%") ? (" (%" + "+" + numFmt.substring(1) + ")") : (" (%+.1f)");
        put(sb, fmt(signFmt, delta), col);
    }

    private static void put(SpannableStringBuilder sb, String text, int color) {
        int a = sb.length();
        sb.append(text);
        sb.setSpan(new ForegroundColorSpan(color), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private TextView makeMono(Context c, float sp, boolean bold, int color) {
        TextView tv = new TextView(c);
        tv.setTypeface(Typeface.MONOSPACE, bold ? Typeface.BOLD : Typeface.NORMAL);
        tv.setFontFeatureSettings("tnum");
        tv.setTextSize(sp);
        tv.setTextColor(color);
        return tv;
    }

    private TextView makeBtn(Context c, String label) {
        TextView tv = makeMono(c, 10f, false, COL_VALUE);
        tv.setSingleLine(true);
        tv.setText(label);
        tv.setPadding(Math.round(9 * dp), Math.round(4 * dp), Math.round(9 * dp), Math.round(4 * dp));
        tv.setBackground(makeBg(BG_BTN, BORDER, 6 * dp));
        tv.setClickable(true);
        return tv;
    }

    private static GradientDrawable makeBg(int fill, int stroke, float r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(r);
        d.setStroke(1, stroke);
        return d;
    }

    private static String fmt(String f, Object... a) {
        return String.format(Locale.ROOT, f, a);
    }
}
