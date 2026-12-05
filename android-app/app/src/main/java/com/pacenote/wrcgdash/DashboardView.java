package com.pacenote.wrcgdash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

final class DashboardView extends View {
    private static final int BACKGROUND = Color.rgb(5, 7, 8);
    private static final int ORANGE = Color.rgb(255, 91, 43);
    private static final int RED = Color.rgb(255, 48, 72);
    private static final int WHITE = Color.rgb(238, 243, 246);

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect textBounds = new Rect();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ThemeRenderer themeRenderer = new ThemeRenderer();
    private final ThemeRenderer.State renderState = new ThemeRenderer.State();

    private DashboardTheme theme;
    private float wheelSpeedKph;
    private float rpm;
    private String gear = "N";
    private String connectionState = "OFFLINE";
    private String endpoint = "未配置";
    private boolean receiving;
    private boolean redline;
    private boolean flashOn;
    private boolean flashEnabled = true;
    private boolean noFlashInFifth;
    private boolean noFlashInSixth;
    private boolean showStageLength = true;
    private boolean showStageFinish = true;
    private boolean flashRunning;
    private boolean previewMode;
    private float throttle;
    private float brake;
    private float stageTimeMs;
    private float stageProgress;
    private float stageDistanceKm;
    private float stageLengthKm;
    private boolean stageReady;
    private boolean stageWasRunning;
    private boolean stageLaunchTriggered;
    private long stageResultMs = -1L;
    private boolean stageResultFlashOn;
    private float stageLastTimeMs;
    private float stageLastProgress;
    private int[] bandThresholds = {3600, 4800, 6100};
    private int redlineThreshold = 7000;

    private final Runnable staleRunnable = () -> {
        receiving = false;
        stopRedline();
        invalidate();
    };

    private final Runnable flashRunnable = new Runnable() {
        @Override
        public void run() {
            if (!redline || !shouldFlash()) {
                flashRunning = false;
                flashOn = true;
                invalidate();
                return;
            }
            flashOn = !flashOn;
            invalidate();
            handler.postDelayed(this, 55L);
        }
    };

    private final Runnable stageResultFlashRunnable = new Runnable() {
        @Override
        public void run() {
            if (stageResultMs < 0 || previewMode) return;
            stageResultFlashOn = !stageResultFlashOn;
            invalidate();
            handler.postDelayed(this, 180L);
        }
    };

    DashboardView(Context context) {
        super(context);
        setBackgroundColor(BACKGROUND);
        setKeepScreenOn(true);
        Typeface condensed = Typeface.create("sans-serif-condensed", Typeface.BOLD);
        text.setTypeface(condensed);
    }

    void setTelemetry(TelemetryFrame frame) {
        wheelSpeedKph = Math.max(0, frame.speedKph);
        rpm = Math.max(0, frame.rpm);
        gear = frame.gear == null || frame.gear.isEmpty() ? "N" : frame.gear;
        throttle = frame.throttle;
        brake = frame.brake;
        updateStageState(frame);
        receiving = true;
        handler.removeCallbacks(staleRunnable);
        handler.postDelayed(staleRunnable, 700L);

        boolean nextRedline = rpm >= redlineThreshold;
        if (nextRedline && !redline) {
            redline = true;
            flashOn = true;
        } else if (!nextRedline) {
            stopRedline();
        }
        updateFlashAnimation();
        invalidate();
    }

    void setPreviewMode(boolean enabled) {
        previewMode = enabled;
        receiving = enabled;
        handler.removeCallbacks(staleRunnable);
        handler.removeCallbacks(flashRunnable);
        handler.removeCallbacks(stageResultFlashRunnable);
        flashRunning = false;
        stageResultMs = -1L;
        stageReady = false;
        stageLaunchTriggered = false;
        stageLastTimeMs = 0f;
        stageLastProgress = 0f;
        redline = false;
        flashOn = true;
        invalidate();
    }

    private void updateStageState(TelemetryFrame frame) {
        float previousStageTimeMs = stageLastTimeMs;
        float previousStageProgress = stageLastProgress;
        stageTimeMs = Math.max(0, frame.stageTimeMs);
        stageProgress = Math.max(0, Math.min(1, frame.stageProgress));
        stageDistanceKm = Math.max(0, frame.stageDistanceKm);
        stageLengthKm = Math.max(0, frame.stageLengthKm);
        if (previewMode || stageLengthKm <= 0) {
            stageReady = false;
            stageLastTimeMs = stageTimeMs;
            stageLastProgress = stageProgress;
            return;
        }

        if (stageTimeMs > 3_600_000f) {
            stageReady = false;
            stageWasRunning = false;
            stageLastTimeMs = stageTimeMs;
            stageLastProgress = stageProgress;
            return;
        }

        boolean preStart = stageTimeMs < 800 && stageDistanceKm < 0.03f;
        if (preStart) {
            if (stageResultMs >= 0 || previousStageTimeMs > 5000f) {
                stageResultMs = -1L;
                stageLaunchTriggered = false;
                stageWasRunning = false;
                handler.removeCallbacks(stageResultFlashRunnable);
            }
            if (frame.throttle > 0.03f) stageLaunchTriggered = true;
            stageReady = !stageLaunchTriggered;
            stageLastTimeMs = stageTimeMs;
            stageLastProgress = stageProgress;
            return;
        }

        stageReady = false;
        if (stageProgress < 0.98f && stageTimeMs > 1000f) stageWasRunning = true;

        boolean nearFinish = stageProgress >= 0.99982f || (
            stageLengthKm > 0 && stageLengthKm - stageDistanceKm <= 0.0012f
        );
        boolean forcedFinishState = "N".equals(gear)
            && brake >= 0.80f
            && stageTimeMs > 10000f
            && stageProgress >= 0.9995f;
        boolean timerRolledBack = previousStageTimeMs > 0
            && stageTimeMs < previousStageTimeMs - 2f;
        if (
            stageWasRunning
            && (
                forcedFinishState
                || (nearFinish && timerRolledBack && stageProgress >= previousStageProgress)
            )
            && stageProgress >= previousStageProgress
            && stageResultMs < 0
        ) {
            stageResultMs = Math.round(stageTimeMs);
            stageResultFlashOn = true;
            handler.removeCallbacks(stageResultFlashRunnable);
            handler.post(stageResultFlashRunnable);
        }

        stageLastTimeMs = stageTimeMs;
        stageLastProgress = stageProgress;
    }

    void setConnectionState(String state, String detail) {
        connectionState = state;
        if (!"LIVE".equals(state)) {
            receiving = false;
            stopRedline();
        }
        invalidate();
    }

    void setEndpoint(String value) {
        endpoint = value == null ? "未配置" : value;
        invalidate();
    }

    void configure(
        int[] thresholds,
        int newRedlineThreshold,
        boolean redlineFlash,
        boolean newNoFlashInFifth,
        boolean newNoFlashInSixth,
        boolean stageLengthEnabled,
        boolean stageFinishEnabled,
        DashboardTheme newTheme
    ) {
        if (thresholds != null && thresholds.length == 3) {
            bandThresholds = thresholds.clone();
        }
        redlineThreshold = Math.max(1000, newRedlineThreshold);
        flashEnabled = redlineFlash;
        noFlashInFifth = newNoFlashInFifth;
        noFlashInSixth = newNoFlashInSixth;
        showStageLength = stageLengthEnabled;
        showStageFinish = stageFinishEnabled;
        if (newTheme != null) {
            theme = newTheme;
            setBackgroundColor(theme.background);
        }
        if (!flashEnabled) {
            handler.removeCallbacks(flashRunnable);
            flashOn = true;
            flashRunning = false;
        }
        updateRedlineState();
        invalidate();
    }

    private void updateRedlineState() {
        boolean nextRedline = receiving && rpm >= redlineThreshold;
        if (nextRedline) {
            redline = true;
            flashOn = true;
        } else {
            stopRedline();
        }
        updateFlashAnimation();
    }

    private void stopRedline() {
        redline = false;
        flashOn = true;
        flashRunning = false;
        handler.removeCallbacks(flashRunnable);
    }

    private boolean shouldFlash() {
        return flashEnabled
            && !(noFlashInFifth && "5".equals(gear))
            && !(noFlashInSixth && "6".equals(gear));
    }

    private void updateFlashAnimation() {
        if (redline && shouldFlash()) {
            if (!flashRunning) {
                flashRunning = true;
                handler.removeCallbacks(flashRunnable);
                handler.post(flashRunnable);
            }
        } else {
            flashRunning = false;
            flashOn = true;
            handler.removeCallbacks(flashRunnable);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float height = getHeight();
        if (width <= 0f || height <= 0f) return;

        if (!previewMode && showStageFinish && stageResultMs >= 0) {
            drawStageResult(canvas, width, height);
            return;
        }
        if (!previewMode && showStageLength && stageReady) {
            drawStageReady(canvas, width, height);
            return;
        }
        renderState.set(
            rpm,
            wheelSpeedKph,
            stageTimeMs,
            gear,
            bandThresholds,
            redline,
            shouldFlash(),
            flashOn,
            connectionState,
            endpoint
        );
        themeRenderer.draw(canvas, width, height, theme, renderState);
    }

    private void drawStageReady(Canvas canvas, float width, float height) {
        paint.setColor(BACKGROUND);
        canvas.drawRect(0, 0, width, height, paint);
        String value = formatLength(stageLengthKm);
        String unit = "KM";
        text.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        text.setColor(WHITE);
        text.setTextSize(200f);
        float measured = Math.max(1f, text.measureText(value));
        text.setTextSize(Math.min(height * 0.72f, 200f * (width * 0.70f / measured)));
        text.getTextBounds(value, 0, value.length(), textBounds);
        float numberSize = text.getTextSize();
        Paint unitPaint = new Paint(text);
        unitPaint.setTextSize(numberSize * 0.30f);
        unitPaint.setColor(ORANGE);
        unitPaint.setTextAlign(Paint.Align.LEFT);
        float numberWidth = text.measureText(value);
        float gap = numberSize * 0.08f;
        float unitWidth = unitPaint.measureText(unit);
        float startX = (width - numberWidth - gap - unitWidth) / 2f;
        float baseline = height * 0.55f - textBounds.exactCenterY();
        text.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(value, startX, baseline, text);
        canvas.drawText(unit, startX + numberWidth + gap,
            baseline - numberSize * 0.04f, unitPaint);
    }

    private void drawStageResult(Canvas canvas, float width, float height) {
        paint.setColor(stageResultFlashOn ? Color.rgb(132, 12, 27) : BACKGROUND);
        canvas.drawRect(0, 0, width, height, paint);
        String value = formatStageTime(stageResultMs);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        text.setTextSize(200f);
        float measured = Math.max(1f, text.measureText(value));
        text.setTextSize(Math.min(height * 0.62f, 200f * (width * 0.92f / measured)));
        text.setColor(stageResultFlashOn ? Color.WHITE : RED);
        text.getTextBounds(value, 0, value.length(), textBounds);
        canvas.drawText(value, width / 2f, height * 0.55f - textBounds.exactCenterY(), text);
        text.setTextSize(Math.max(18f, height * 0.05f));
        text.setColor(stageResultFlashOn ? Color.WHITE : Color.rgb(255, 194, 194));
        canvas.drawText("STAGE COMPLETE", width / 2f, height * 0.79f, text);
    }

    private static String formatLength(float lengthKm) {
        if (lengthKm >= 100f) return String.format(java.util.Locale.US, "%.0f", lengthKm);
        if (lengthKm >= 10f) return String.format(java.util.Locale.US, "%.1f", lengthKm);
        return String.format(java.util.Locale.US, "%.3f", lengthKm);
    }

    private static String formatStageTime(long durationMs) {
        long value = Math.max(0L, durationMs);
        long minutes = value / 60000L;
        long seconds = (value / 1000L) % 60L;
        long millis = value % 1000L;
        return String.format(java.util.Locale.US, "%02d'%02d''%03d", minutes, seconds, millis);
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null);
        super.onDetachedFromWindow();
    }
}
