package com.pacenote.wrcgdash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

final class DashboardView extends View {
    private static final int BACKGROUND = Color.rgb(5, 7, 8);
    private static final int INACTIVE = Color.rgb(16, 22, 25);
    private static final int GREEN = Color.rgb(57, 227, 156);
    private static final int YELLOW = Color.rgb(255, 197, 78);
    private static final int ORANGE = Color.rgb(255, 91, 43);
    private static final int RED = Color.rgb(255, 48, 72);
    private static final int TRACK = Color.rgb(20, 25, 29);
    private static final int RING = Color.rgb(38, 46, 51);
    private static final int WHITE = Color.rgb(238, 243, 246);
    private static final int MUTED = Color.rgb(136, 147, 153);
    private static final int SLIP_COLOR = Color.rgb(255, 183, 62);
    private static final int AIRBORNE_COLOR = Color.rgb(55, 209, 255);
    private static final float STOPPED_SPEED_KPH = 1f;
    private static final float SEVERE_SLIP_RATIO = 1.2f;
    private static final float SEVERE_SLIP_MARGIN_KPH = 5f;
    private static final int WHEEL_NORMAL = 0;
    private static final int WHEEL_SLIP = 1;
    private static final int WHEEL_AIRBORNE = 2;
    private static final int WHEEL_LOCKED = 3;

    /** 表盘起始角与总扫描角（0° 指向右侧，顺时针为正）。 */
    private static final float START_ANGLE = 135f;
    private static final float SWEEP_ANGLE = 270f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint needlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hubPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path needlePath = new Path();
    private final RectF ringRect = new RectF();
    private final Rect textBounds = new Rect();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private float wheelSpeedKph;
    private float rpm;
    private float maxRpm = 8000f;
    private float rpmDisplay;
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
    private boolean showWheelSlip;
    private boolean showWheelAirborne;
    private boolean flashRunning;
    private boolean needleAnimating;
    private int theme;
    private boolean previewMode;
    private float throttle;
    private float brake;
    private float steering;
    private float[] tireContactSpeedsKph = new float[]{0f, 0f, 0f, 0f};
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

    private final Runnable needleRunnable = new Runnable() {
        @Override
        public void run() {
            float delta = rpm - rpmDisplay;
            if (Math.abs(delta) < 8f) {
                rpmDisplay = rpm;
                needleAnimating = false;
                invalidate();
                return;
            }
            rpmDisplay += delta * 0.22f;
            invalidate();
            postOnAnimation(this);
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
        big.setTypeface(condensed);
        needlePaint.setStyle(Paint.Style.FILL);
        hubPaint.setStyle(Paint.Style.FILL);
        glowPaint.setStyle(Paint.Style.FILL);
    }

    void setTelemetry(TelemetryFrame frame) {
        wheelSpeedKph = Math.max(0, frame.speedKph);
        rpm = Math.max(0, frame.rpm);
        maxRpm = Math.max(1000, frame.maxRpm);
        gear = frame.gear == null || frame.gear.isEmpty() ? "N" : frame.gear;
        throttle = frame.throttle;
        brake = frame.brake;
        steering = Math.max(-1f, Math.min(1f, frame.steering));
        tireContactSpeedsKph = frame.wheelSpeedsKph.clone();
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
        startNeedleAnimation();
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
        boolean wheelSlipEnabled,
        boolean wheelAirborneEnabled,
        int newTheme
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
        showWheelSlip = wheelSlipEnabled;
        showWheelAirborne = wheelAirborneEnabled;
        theme = Math.max(0, Math.min(3, newTheme));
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

    private void startNeedleAnimation() {
        if (needleAnimating) return;
        needleAnimating = true;
        postOnAnimation(needleRunnable);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float height = getHeight();
        if (width <= 0 || height <= 0) return;

        if (!previewMode && showStageFinish && stageResultMs >= 0) {
            drawStageResult(canvas, width, height);
            return;
        }
        if (!previewMode && showStageLength && stageReady) {
            drawStageReady(canvas, width, height);
            return;
        }

        if (theme == 0) {
            drawSixBandTheme(canvas, width, height);
            drawRedlineOverlay(canvas, width, height);
            return;
        }
        if (theme == 2) {
            drawTelemetryRigTheme(canvas, width, height);
            drawRedlineOverlay(canvas, width, height);
            return;
        }
        if (theme == 3) {
            drawCoreGearTheme(canvas, width, height);
            return;
        }

        float radius = Math.min(height * 0.43f, width * 0.27f);
        float centerX = Math.max(radius * 1.06f, Math.min(width * 0.31f, radius * 1.16f));
        float centerY = height * 0.50f;

        drawBackdrop(canvas, width, height, centerX, centerY, radius);
        drawDial(canvas, centerX, centerY, radius);
        drawGear(canvas, centerX, centerY, radius);
        drawNeedle(canvas, centerX, centerY, radius);
        drawReadout(canvas, width, height, centerX + radius * 1.20f);
        drawStatus(canvas, width, height);
        drawRedlineOverlay(canvas, width, height);
    }

    private void drawRedlineOverlay(Canvas canvas, float width, float height) {
        if (!redline || !flashOn || !shouldFlash()) return;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(72, 255, 24, 56));
        canvas.drawRect(0, 0, width, height, paint);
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

    private void drawSixBandTheme(Canvas canvas, float width, float height) {
        float columnWidth = width / 6f;
        int activePairs = redline
            ? 3
            : rpm >= bandThresholds[2] ? 3
            : rpm >= bandThresholds[1] ? 2
            : rpm >= bandThresholds[0] ? 1
            : 0;
        for (int index = 0; index < 6; index += 1) {
            int pair = Math.min(index, 5 - index);
            boolean active = activePairs > pair;
            int light;
            if (redline) light = flashOn ? RED : Color.rgb(126, 8, 21);
            else if (pair == 0) light = GREEN;
            else if (pair == 1) light = YELLOW;
            else light = ORANGE;
            paint.setColor(active ? light : INACTIVE);
            canvas.drawRect(index * columnWidth, 0, (index + 1) * columnWidth, height, paint);
            paint.setColor(Color.BLACK);
            canvas.drawRect((index + 1) * columnWidth - 1f, 0,
                (index + 1) * columnWidth, height, paint);
        }

        text.setTextAlign(Paint.Align.CENTER);
        text.setColor(WHITE);
        text.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        text.setTextSize(height * 0.044f);
        canvas.drawText(Math.round(rpm) + " RPM", width * 0.5f, height * 0.075f, text);

        drawLargeGear(canvas, width / 2f, height * 0.50f, height * 0.80f);

        text.setTextSize(height * 0.070f);
        text.setColor(WHITE);
        canvas.drawText(
            String.format(java.util.Locale.US, "%03d KM/H", Math.round(wheelSpeedKph)),
            width * 0.5f,
            height * 0.93f,
            text
        );
        drawStatus(canvas, width, height);
    }

    private void drawTelemetryRigTheme(Canvas canvas, float width, float height) {
        paint.setColor(redline && flashOn && shouldFlash() ? Color.rgb(74, 0, 13) : BACKGROUND);
        canvas.drawRect(0, 0, width, height, paint);

        float side = width * 0.07f;
        float top = height * 0.075f;
        float barHeight = height * 0.075f;
        drawTopRpmBar(canvas, side, top, width - side * 2f, barHeight);

        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        text.setColor(WHITE);
        text.setTextSize(height * 0.090f);
        canvas.drawText(
            String.format(java.util.Locale.US, "%d KM/H", Math.round(wheelSpeedKph)),
            width * 0.5f,
            height * 0.80f,
            text
        );

        drawLargeGear(canvas, width * 0.5f, height * 0.45f, height * 0.50f);
        drawPedalAxis(canvas, width * 0.5f, height * 0.905f, width * 0.22f, height * 0.035f);

        drawTelemetryWheel(canvas, width * 0.20f, height * 0.38f, height, 0, true);
        drawTelemetryWheel(canvas, width * 0.80f, height * 0.38f, height, 1, true);
        drawTelemetryWheel(canvas, width * 0.20f, height * 0.73f, height, 2, false);
        drawTelemetryWheel(canvas, width * 0.80f, height * 0.73f, height, 3, false);
        drawStatus(canvas, width, height);
    }

    private void drawCoreGearTheme(Canvas canvas, float width, float height) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(BACKGROUND);
        canvas.drawRect(0, 0, width, height, paint);

        boolean outerActive = redline || rpm >= bandThresholds[0];
        boolean middleActive = redline || rpm >= bandThresholds[1];
        boolean coreActive = redline || rpm >= bandThresholds[2];
        float sideBottom = height * 0.62651f;
        float coreBottom = height * 0.74871f;
        drawCoreColumn(canvas, 0f, width * 0.15078f, sideBottom, GREEN, outerActive);
        drawCoreColumn(canvas, width * 0.15078f, width * 0.30234f,
            sideBottom, YELLOW, middleActive);
        drawCoreColumn(canvas, width * 0.69766f, width * 0.84922f,
            sideBottom, YELLOW, middleActive);
        drawCoreColumn(canvas, width * 0.84922f, width, sideBottom, GREEN, outerActive);

        RectF core = new RectF(
            width * 0.30234f,
            0f,
            width * 0.69766f,
            coreBottom
        );
        boolean flashing = redline && shouldFlash() && flashOn;
        paint.setColor(flashing
            ? RED
            : coreActive ? Color.rgb(137, 10, 28) : BACKGROUND);
        canvas.drawRect(core, paint);

        drawCoreGear(canvas, width * 0.5f, height * 0.385f, height * 0.57f);

        drawCenteredReadout(
            canvas,
            width * 0.145f,
            sideBottom,
            height,
            String.format(java.util.Locale.US, "%04d", Math.round(rpm)),
            "RPM",
            height * 0.140f
        );
        drawCenteredReadout(
            canvas,
            width * 0.852f,
            sideBottom,
            height,
            String.format(java.util.Locale.US, "%03d", Math.round(wheelSpeedKph)),
            "KM/H",
            height * 0.140f
        );
        drawCenteredReadout(
            canvas,
            width * 0.5f,
            coreBottom,
            height,
            formatStageTime(Math.round(stageTimeMs)),
            "STAGE TIME",
            height * 0.113f
        );
    }

    private void drawCoreColumn(
        Canvas canvas,
        float left,
        float right,
        float bottom,
        int activeColor,
        boolean active
    ) {
        int color;
        if (activeColor == GREEN) {
            color = active ? GREEN : BACKGROUND;
        } else if (activeColor == YELLOW) {
            color = active ? YELLOW : BACKGROUND;
        } else {
            color = active ? ORANGE : BACKGROUND;
        }
        paint.setColor(color);
        canvas.drawRect(left, 0f, right, bottom, paint);
    }

    private void drawCoreGear(
        Canvas canvas,
        float centerX,
        float centerY,
        float targetHeight
    ) {
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        text.setTextSize(100f);
        text.getTextBounds(gear, 0, gear.length(), textBounds);
        text.setTextSize(100f * targetHeight / Math.max(1f, textBounds.height()));
        text.getTextBounds(gear, 0, gear.length(), textBounds);
        text.setColor(WHITE);
        canvas.drawText(gear, centerX, centerY - textBounds.exactCenterY(), text);
    }

    private void drawCenteredReadout(
        Canvas canvas,
        float centerX,
        float areaTop,
        float areaBottom,
        String value,
        String label,
        float valueSize
    ) {
        float labelSize = areaBottom * 0.034f;
        float gap = areaBottom * 0.011f;
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        text.setTextSize(valueSize);
        Paint.FontMetrics valueMetrics = text.getFontMetrics();
        float valueHeight = valueMetrics.descent - valueMetrics.ascent;
        text.setTextSize(labelSize);
        Paint.FontMetrics labelMetrics = text.getFontMetrics();
        float labelHeight = labelMetrics.descent - labelMetrics.ascent;
        float totalHeight = valueHeight + gap + labelHeight;
        float centerY = (areaTop + areaBottom) * 0.5f;
        float valueBaseline = centerY - totalHeight * 0.5f - valueMetrics.ascent;
        float labelBaseline = centerY + totalHeight * 0.5f - labelMetrics.descent;

        text.setTextSize(valueSize);
        text.setColor(WHITE);
        canvas.drawText(value, centerX, valueBaseline, text);
        text.setTextSize(labelSize);
        text.setColor(MUTED);
        canvas.drawText(label, centerX, labelBaseline, text);
    }

    private void drawTopRpmBar(Canvas canvas, float left, float top, float width, float height) {
        int bulbs = 20;
        float cellWidth = width / bulbs;
        float centerY = top + height * 0.5f;
        float radius = Math.min(height * 0.40f, cellWidth * 0.30f);
        float gap = cellWidth - radius * 2f;
        float ratio = maxRpm > 0 ? Math.max(0, Math.min(1, rpm / maxRpm)) : 0;
        int activeBulbs = (int) Math.ceil(ratio * bulbs);
        for (int index = 0; index < bulbs; index += 1) {
            float cx = left + cellWidth * (index + 0.5f);
            boolean active = index < activeBulbs;
            int activeColor = index < bulbs * 0.72f
                ? GREEN
                : index < bulbs * 0.88f ? YELLOW : RED;
            int color = redline && flashOn && shouldFlash()
                ? RED
                : active ? activeColor : Color.rgb(29, 36, 39);
            if (active) {
                paint.setColor(Color.argb(
                    redline ? 90 : 45,
                    Color.red(color),
                    Color.green(color),
                    Color.blue(color)
                ));
                canvas.drawCircle(cx, centerY, radius * 1.65f, paint);
            }
            paint.setColor(color);
            canvas.drawCircle(cx, centerY, radius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, radius * 0.13f));
            paint.setColor(active ? Color.argb(170, 255, 255, 255) : Color.rgb(55, 65, 69));
            canvas.drawCircle(cx, centerY, radius, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    private void drawPedalAxis(Canvas canvas, float centerX, float centerY, float width, float height) {
        float clampedThrottle = Math.max(0f, Math.min(1f, throttle));
        float clampedBrake = Math.max(0f, Math.min(1f, brake));
        float left = centerX - width;
        float right = centerX + width;
        float half = width;
        paint.setColor(Color.rgb(25, 32, 35));
        RectF track = new RectF(left, centerY - height * 0.5f, right, centerY + height * 0.5f);
        canvas.drawRoundRect(track, height * 0.5f, height * 0.5f, paint);

        paint.setColor(Color.rgb(255, 72, 88));
        if (clampedBrake > 0f) {
            RectF brakeRect = new RectF(
                centerX - half * clampedBrake,
                centerY - height * 0.5f,
                centerX,
                centerY + height * 0.5f
            );
            canvas.drawRoundRect(brakeRect, height * 0.5f, height * 0.5f, paint);
        }
        paint.setColor(GREEN);
        if (clampedThrottle > 0f) {
            RectF throttleRect = new RectF(
                centerX,
                centerY - height * 0.5f,
                centerX + half * clampedThrottle,
                centerY + height * 0.5f
            );
            canvas.drawRoundRect(throttleRect, height * 0.5f, height * 0.5f, paint);
        }
        paint.setColor(Color.WHITE);
        canvas.drawRect(centerX - 1.5f, centerY - height * 0.8f,
            centerX + 1.5f, centerY + height * 0.8f, paint);

        text.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        text.setTextSize(height * 1.15f);
        text.setTextAlign(Paint.Align.LEFT);
        text.setColor(Color.rgb(255, 105, 116));
        canvas.drawText(
            "BRK " + signedPercent(-Math.round(clampedBrake * 100)),
            left,
            centerY - height * 1.0f,
            text
        );
        text.setTextAlign(Paint.Align.RIGHT);
        text.setColor(Color.rgb(88, 235, 171));
        canvas.drawText(
            "THR " + signedPercent(Math.round(clampedThrottle * 100)),
            right,
            centerY - height * 1.0f,
            text
        );
    }

    private void drawTelemetryWheel(
        Canvas canvas,
        float cx,
        float cy,
        float height,
        int index,
        boolean front
    ) {
        int status = wheelStatus(index);
        int color = status == WHEEL_SLIP
            ? SLIP_COLOR
            : status == WHEEL_AIRBORNE
                ? AIRBORNE_COLOR
                : status == WHEEL_LOCKED ? RED : GREEN;
        canvas.save();
        canvas.rotate(front ? steering * 24f : 0f, cx, cy);
        paint.setColor(color);
        RectF tire = new RectF(
            cx - height * 0.045f,
            cy - height * 0.105f,
            cx + height * 0.045f,
            cy + height * 0.105f
        );
        canvas.drawRoundRect(tire, height * 0.025f, height * 0.025f, paint);
        paint.setColor(Color.rgb(9, 14, 16));
        RectF rim = new RectF(
            cx - height * 0.022f,
            cy - height * 0.060f,
            cx + height * 0.022f,
            cy + height * 0.060f
        );
        canvas.drawRoundRect(rim, height * 0.014f, height * 0.014f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1.5f, height * 0.004f));
        paint.setColor(color);
        canvas.drawLine(cx, cy - height * 0.05f, cx, cy + height * 0.05f, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.restore();

        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        text.setTextSize(height * 0.058f);
        text.setColor(WHITE);
        boolean leftSide = index == 0 || index == 2;
        float speedX = cx + (leftSide ? -height * 0.115f : height * 0.115f);
        text.setTextAlign(leftSide ? Paint.Align.RIGHT : Paint.Align.LEFT);
        canvas.drawText(Math.round(Math.abs(tireContactSpeedsKph[index])) + "", speedX, cy, text);
        text.setTextSize(height * 0.028f);
        text.setColor(Color.rgb(151, 163, 168));
        canvas.drawText("KM/H", speedX, cy + height * 0.040f, text);
    }

    private int wheelStatus(int index) {
        float wheel = Math.abs(wheelSpeedKph);
        float contact = Math.abs(tireContactSpeedsKph[index]);

        // A rotating wheel with no contact-point ground motion is off the ground.
        if (wheel > STOPPED_SPEED_KPH && contact <= STOPPED_SPEED_KPH) {
            return showWheelAirborne ? WHEEL_AIRBORNE : WHEEL_NORMAL;
        }
        // A stationary wheel sliding over moving ground is locked.
        if (wheel <= STOPPED_SPEED_KPH && contact > STOPPED_SPEED_KPH) {
            return showWheelSlip ? WHEEL_LOCKED : WHEEL_NORMAL;
        }
        // Strong wheel-speed excess over contact speed indicates severe spin.
        if (
            wheel > SEVERE_SLIP_MARGIN_KPH
            && wheel > contact * SEVERE_SLIP_RATIO + SEVERE_SLIP_MARGIN_KPH
        ) {
            return showWheelSlip ? WHEEL_SLIP : WHEEL_NORMAL;
        }
        return WHEEL_NORMAL;
    }

    private static String signedPercent(int value) {
        return value > 0 ? "+" + value : String.valueOf(value);
    }

    private void drawLargeGear(Canvas canvas, float centerX, float centerY, float targetHeight) {
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        text.setTextSize(100f);
        text.getTextBounds(gear, 0, gear.length(), textBounds);
        text.setTextSize(100f * targetHeight / Math.max(1f, textBounds.height()));
        text.getTextBounds(gear, 0, gear.length(), textBounds);
        text.setColor(redline ? Color.rgb(255, 72, 88) : ORANGE);
        text.setShadowLayer(
            Math.max(8f, targetHeight * 0.04f),
            0f,
            Math.max(4f, targetHeight * 0.012f),
            Color.BLACK
        );
        canvas.drawText(gear, centerX, centerY - textBounds.exactCenterY(), text);
        text.clearShadowLayer();
    }

    private void drawBackdrop(Canvas canvas, float width, float height, float cx, float cy, float radius) {
        glowPaint.setShader(new RadialGradient(
            cx, cy, radius * 1.7f,
            new int[]{Color.argb(46, 255, 91, 43), Color.argb(0, 255, 91, 43)},
            null,
            Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(cx, cy, radius * 1.7f, glowPaint);

        glowPaint.setShader(new RadialGradient(
            width * 0.5f, height * 1.1f, width * 0.8f,
            new int[]{Color.argb(24, 0, 0, 0), Color.argb(0, 0, 0, 0)},
            null,
            Shader.TileMode.CLAMP
        ));
        canvas.drawRect(0, 0, width, height, glowPaint);
        glowPaint.setShader(null);
    }

    private void drawDial(Canvas canvas, float cx, float cy, float radius) {
        // 表盘底色
        paint.setShader(new RadialGradient(
            cx, cy, radius,
            new int[]{Color.rgb(13, 17, 20), Color.rgb(7, 10, 12)},
            null,
            Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(cx, cy, radius, paint);
        paint.setShader(null);

        // 外圈
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(1.5f, radius * 0.008f));
        stroke.setColor(RING);
        canvas.drawCircle(cx, cy, radius, stroke);

        float bandRadius = radius * 0.86f;
        float bandWidth = radius * 0.070f;
        ringRect.set(cx - bandRadius, cy - bandRadius, cx + bandRadius, cy + bandRadius);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(bandWidth);
        paint.setStrokeCap(Paint.Cap.ROUND);

        // 未点亮底环
        paint.setColor(TRACK);
        canvas.drawArc(ringRect, START_ANGLE, SWEEP_ANGLE, false, paint);

        // 分段着色
        float span1 = angleFor(bandThresholds[0]);
        float span2 = angleFor(bandThresholds[1]);
        float span3 = angleFor(bandThresholds[2]);
        float end = START_ANGLE + SWEEP_ANGLE;

        paint.setColor(theme == 1 ? Color.rgb(55, 209, 255) : GREEN);
        canvas.drawArc(ringRect, START_ANGLE, span1 - START_ANGLE, false, paint);
        paint.setColor(YELLOW);
        canvas.drawArc(ringRect, span1, span2 - span1, false, paint);
        paint.setColor(ORANGE);
        canvas.drawArc(ringRect, span2, span3 - span2, false, paint);

        int redColor = redline ? (flashOn ? RED : Color.rgb(126, 8, 21)) : RED;
        paint.setColor(redColor);
        canvas.drawArc(ringRect, span3, end - span3, false, paint);
        paint.setStrokeCap(Paint.Cap.BUTT);

        // 红转高亮
        if (redline) {
            stroke.setStrokeWidth(bandWidth * 1.9f);
            stroke.setColor(Color.argb(flashOn ? 90 : 30, 255, 48, 72));
            canvas.drawArc(ringRect, span3, end - span3, false, stroke);
        }
        stroke.setStyle(Paint.Style.STROKE);

        drawTicks(canvas, cx, cy, radius);
    }

    private void drawTicks(Canvas canvas, float cx, float cy, float radius) {
        int step = maxRpm <= 8000f ? 250 : 500;
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));

        for (float value = 0; value <= maxRpm + 1f; value += step) {
            boolean major = Math.abs(value % 1000f) < 1f;
            float angle = (float) Math.toRadians(angleFor(value));
            float cos = (float) Math.cos(angle);
            float sin = (float) Math.sin(angle);

            float inner = radius * (major ? 0.900f : 0.925f);
            float outer = radius * 0.975f;

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(major ? radius * 0.016f : radius * 0.008f);
            paint.setColor(major ? Color.rgb(196, 206, 212) : Color.rgb(92, 103, 110));
            canvas.drawLine(
                cx + cos * inner, cy + sin * inner,
                cx + cos * outer, cy + sin * outer,
                paint
            );

            if (major) {
                text.setTextSize(radius * 0.115f);
                text.setColor(Color.rgb(178, 189, 195));
                String label = String.valueOf(Math.round(value / 1000f));
                float labelRadius = radius * 0.775f;
                text.getTextBounds(label, 0, label.length(), textBounds);
                canvas.drawText(
                    label,
                    cx + cos * labelRadius,
                    cy + sin * labelRadius - textBounds.exactCenterY(),
                    text
                );
            }
        }
        paint.setStrokeCap(Paint.Cap.BUTT);
    }

    private void drawNeedle(Canvas canvas, float cx, float cy, float radius) {
        float angle = (float) Math.toRadians(angleFor(rpmDisplay));
        float cos = (float) Math.cos(angle);
        float sin = (float) Math.sin(angle);

        float tip = radius * 0.80f;
        float tail = radius * 0.16f;
        float halfWidth = radius * 0.026f;

        needlePath.reset();
        needlePath.moveTo(cx + cos * tip, cy + sin * tip);
        needlePath.lineTo(cx - sin * halfWidth, cy + cos * halfWidth);
        needlePath.lineTo(cx - cos * tail, cy - sin * tail);
        needlePath.lineTo(cx + sin * halfWidth, cy - cos * halfWidth);
        needlePath.close();

        int needleColor = redline ? RED : (theme == 1 ? Color.rgb(55, 209, 255) : ORANGE);
        needlePaint.setColor(needleColor);
        needlePaint.setShadowLayer(radius * 0.045f, 0f, 0f,
            Color.argb(redline ? 200 : 130, Color.red(needleColor), Color.green(needleColor), Color.blue(needleColor)));
        canvas.drawPath(needlePath, needlePaint);
        needlePaint.clearShadowLayer();

        // 指针高光
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(radius * 0.012f);
        paint.setColor(Color.argb(150, 255, 255, 255));
        canvas.drawLine(
            cx + cos * radius * 0.10f, cy + sin * radius * 0.10f,
            cx + cos * radius * 0.68f, cy + sin * radius * 0.68f,
            paint
        );

        // 中心轴
        hubPaint.setColor(Color.rgb(12, 16, 19));
        canvas.drawCircle(cx, cy, radius * 0.085f, hubPaint);
        hubPaint.setColor(Color.rgb(48, 57, 63));
        canvas.drawCircle(cx, cy, radius * 0.070f, hubPaint);
        hubPaint.setColor(needleColor);
        canvas.drawCircle(cx, cy, radius * 0.032f, hubPaint);
    }

    private void drawGear(Canvas canvas, float cx, float cy, float radius) {
        big.setTextAlign(Paint.Align.CENTER);
        big.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        big.setTextSize(radius * 0.50f);
        big.setColor(redline ? Color.rgb(255, 72, 88) : Color.rgb(216, 224, 229));
        big.getTextBounds(gear, 0, gear.length(), textBounds);
        float baseline = cy + radius * 0.60f - textBounds.exactCenterY();
        canvas.drawText(gear, cx, baseline, big);
    }

    private void drawReadout(Canvas canvas, float width, float height, float left) {
        float columnWidth = width - left - height * 0.05f;
        if (columnWidth <= 0) return;
        float centerX = left + columnWidth / 2f;

        text.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));

        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(height * 0.036f);
        text.setColor(MUTED);
        text.setLetterSpacing(0.24f);
        text.getTextBounds("SPEED", 0, 5, textBounds);
        canvas.drawText("SPEED", centerX, height * 0.315f, text);
        text.setLetterSpacing(0f);

        big.setTextAlign(Paint.Align.CENTER);
        big.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        big.setTextSize(height * 0.30f);
        big.setColor(WHITE);
        String speed = String.format(java.util.Locale.US, "%d", Math.round(wheelSpeedKph));
        big.getTextBounds(speed, 0, speed.length(), textBounds);
        canvas.drawText(speed, centerX, height * 0.545f, big);

        text.setTextSize(height * 0.042f);
        text.setColor(MUTED);
        text.setLetterSpacing(0.18f);
        canvas.drawText("KM/H", centerX, height * 0.615f, text);
        text.setLetterSpacing(0f);

        text.setTextSize(height * 0.040f);
        text.setColor(Color.rgb(196, 206, 212));
        String rpmLine = Math.round(rpm) + " RPM";
        canvas.drawText(rpmLine, centerX, height * 0.700f, text);

        if (!receiving) {
            text.setTextSize(height * 0.032f);
            text.setColor(MUTED);
            canvas.drawText(receiving ? "" : "等待遥测数据", centerX, height * 0.760f, text);
        }
    }

    private void drawStatus(Canvas canvas, float width, float height) {
        float size = Math.max(10f, height * 0.030f);
        int dotColor = "LIVE".equals(connectionState)
            ? GREEN
            : "CONNECT".equals(connectionState) ? YELLOW : RED;

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(dotColor);
        float dotRadius = size * 0.26f;
        float dotX = size * 0.7f;
        float dotY = height - size * 0.85f;
        canvas.drawCircle(dotX, dotY, dotRadius, paint);

        text.setTextAlign(Paint.Align.LEFT);
        text.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        text.setTextSize(size);
        text.setColor(Color.rgb(142, 153, 159));
        String label = connectionState + "  " + endpoint;
        canvas.drawText(label, dotX + dotRadius * 2.1f, dotY + size * 0.35f, text);
    }

    private float angleFor(float value) {
        if (maxRpm <= 0f) return START_ANGLE;
        float ratio = Math.max(0f, Math.min(1f, value / maxRpm));
        return START_ANGLE + SWEEP_ANGLE * ratio;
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
