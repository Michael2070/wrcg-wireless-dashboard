package com.pacenote.wrcgdash;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;

import java.util.Locale;

final class ThemeRenderer {
    private static final Typeface CONDENSED_BOLD =
        Typeface.create("sans-serif-condensed", Typeface.BOLD);
    private static final Typeface SANS = Typeface.create("sans-serif", Typeface.NORMAL);

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect textBounds = new Rect();

    void draw(Canvas canvas, float width, float height, DashboardTheme theme, State state) {
        if (theme == null || state == null || width <= 0f || height <= 0f) return;
        canvas.drawColor(theme.background);
        for (DashboardTheme.Layer layer : theme.layers) {
            if (layer instanceof DashboardTheme.RectLayer) {
                drawRect(canvas, width, height, (DashboardTheme.RectLayer) layer, state);
            } else if (layer instanceof DashboardTheme.TextLayer) {
                drawText(canvas, width, height, (DashboardTheme.TextLayer) layer, state);
            } else if (layer instanceof DashboardTheme.ReadoutLayer) {
                drawReadout(canvas, width, height, (DashboardTheme.ReadoutLayer) layer, state);
            } else if (layer instanceof DashboardTheme.StatusLayer) {
                drawStatus(canvas, width, height, (DashboardTheme.StatusLayer) layer, state);
            }
        }
    }

    private void drawRect(
        Canvas canvas,
        float width,
        float height,
        DashboardTheme.RectLayer layer,
        State state
    ) {
        if (layer.activation == DashboardTheme.Activation.REDLINE_FLASH
            && !(state.redline && state.flashAllowed && state.flashOn)) {
            return;
        }

        Integer color = layer.fill;
        if (layer.activation == DashboardTheme.Activation.THRESHOLD) {
            boolean active = state.redline
                || state.rpm >= state.thresholds[layer.thresholdIndex];
            if (state.redline && layer.fillRedline != null) {
                boolean flashPhase = state.flashOn
                    && (!layer.redlineFlashGated || state.flashAllowed);
                color = flashPhase
                    ? layer.fillRedline
                    : layer.fillRedlineAlt != null
                        ? layer.fillRedlineAlt
                        : layer.fillActive != null ? layer.fillActive : layer.fillRedline;
            } else if (active) {
                color = layer.fillActive != null ? layer.fillActive : layer.fillInactive;
            } else {
                color = layer.fillInactive;
            }
        }
        if (color == null) return;

        float left = layer.x * width;
        float top = layer.y * height;
        float right = Math.min(width, left + Math.max(1f, layer.width * width));
        float bottom = Math.min(height, top + Math.max(1f, layer.height * height));
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawRect(left, top, right, bottom, paint);
    }

    private void drawText(
        Canvas canvas,
        float width,
        float height,
        DashboardTheme.TextLayer layer,
        State state
    ) {
        prepareText(layer.font, layer.align, layer.letterSpacing);
        text.setColor(state.redline && layer.redlineColor != null
            ? layer.redlineColor
            : layer.color);

        String value = layer.prefix + formatValue(layer.binding, layer.format, state) + layer.suffix;
        float centerX = layer.x * width;
        float centerOrBaselineY = layer.y * height;
        if (layer.vertical == DashboardTheme.VerticalMode.FIT_HEIGHT) {
            text.setTextSize(100f);
            text.getTextBounds(value, 0, value.length(), textBounds);
            float fitted = 100f * (layer.size * height) / Math.max(1f, textBounds.height());
            text.setTextSize(Math.max(1f, fitted));
        } else {
            text.setTextSize(Math.max(1f, layer.size * height));
        }
        text.getTextBounds(value, 0, value.length(), textBounds);

        float baseline = layer.vertical == DashboardTheme.VerticalMode.BASELINE
            ? centerOrBaselineY
            : centerOrBaselineY - textBounds.exactCenterY();
        if (layer.shadowColor != null && layer.shadowRadius > 0f) {
            text.setShadowLayer(
                layer.shadowRadius * height,
                0f,
                layer.shadowDy * height,
                layer.shadowColor
            );
        }
        canvas.drawText(value, centerX, baseline, text);
        text.clearShadowLayer();
    }

    private void drawReadout(
        Canvas canvas,
        float width,
        float height,
        DashboardTheme.ReadoutLayer layer,
        State state
    ) {
        prepareText(layer.font, DashboardTheme.TextAlign.CENTER, 0f);
        String value = formatValue(layer.binding, layer.format, state);

        text.setTextSize(Math.max(1f, layer.valueSize * height));
        Paint.FontMetrics valueMetrics = text.getFontMetrics();
        float valueHeight = valueMetrics.descent - valueMetrics.ascent;
        text.setTextSize(Math.max(1f, layer.labelSize * height));
        Paint.FontMetrics labelMetrics = text.getFontMetrics();
        float labelHeight = labelMetrics.descent - labelMetrics.ascent;
        float gap = layer.gap * height;
        float totalHeight = valueHeight + gap + labelHeight;
        float top = layer.top * height;
        float bottom = layer.bottom * height;
        float centerY = (top + bottom) * 0.5f;
        float valueBaseline = centerY - totalHeight * 0.5f - valueMetrics.ascent;
        float labelBaseline = centerY + totalHeight * 0.5f - labelMetrics.descent;

        text.setTextSize(Math.max(1f, layer.valueSize * height));
        text.setColor(layer.valueColor);
        canvas.drawText(value, layer.x * width, valueBaseline, text);
        text.setTextSize(Math.max(1f, layer.labelSize * height));
        text.setColor(layer.labelColor);
        canvas.drawText(layer.label, layer.x * width, labelBaseline, text);
    }

    private void drawStatus(
        Canvas canvas,
        float width,
        float height,
        DashboardTheme.StatusLayer layer,
        State state
    ) {
        float size = Math.max(layer.minFontSizePx, layer.fontSize * height);
        int dotColor = "LIVE".equals(state.connectionState)
            ? layer.liveColor
            : "CONNECT".equals(state.connectionState)
                ? layer.connectingColor
                : layer.offlineColor;

        float dotRadius = layer.dotRadius * height;
        float dotX = layer.dotX * height;
        float dotY = layer.dotY * height;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(dotColor);
        canvas.drawCircle(dotX, dotY, dotRadius, paint);

        prepareText(layer.font, DashboardTheme.TextAlign.LEFT, 0f);
        text.setTextSize(size);
        text.setColor(layer.labelColor);
        String label = state.connectionState + "  " + state.endpoint;
        canvas.drawText(label, dotX + dotRadius * 2.1f, dotY + size * 0.35f, text);
    }

    private void prepareText(
        DashboardTheme.FontStyle font,
        DashboardTheme.TextAlign align,
        float letterSpacing
    ) {
        text.setTypeface(font == DashboardTheme.FontStyle.SANS ? SANS : CONDENSED_BOLD);
        text.setTextAlign(align == DashboardTheme.TextAlign.LEFT
            ? Paint.Align.LEFT
            : align == DashboardTheme.TextAlign.RIGHT ? Paint.Align.RIGHT : Paint.Align.CENTER);
        text.setLetterSpacing(letterSpacing);
        text.clearShadowLayer();
    }

    private static String formatValue(
        DashboardTheme.Binding binding,
        DashboardTheme.ValueFormat format,
        State state
    ) {
        if (format == DashboardTheme.ValueFormat.GEAR) return state.gear;
        if (format == DashboardTheme.ValueFormat.STAGE_TIME) {
            return formatStageTime(Math.round(state.stageTimeMs));
        }
        float value = binding == DashboardTheme.Binding.RPM
            ? state.rpm
            : binding == DashboardTheme.Binding.SPEED ? state.speedKph : 0f;
        if (format == DashboardTheme.ValueFormat.SPEED_3) {
            return String.format(Locale.US, "%03d", Math.round(value));
        }
        if (format == DashboardTheme.ValueFormat.RPM_4) {
            return String.format(Locale.US, "%04d", Math.round(value));
        }
        return String.valueOf(Math.round(value));
    }

    private static String formatStageTime(long durationMs) {
        long value = Math.max(0L, durationMs);
        long minutes = value / 60000L;
        long seconds = (value / 1000L) % 60L;
        long millis = value % 1000L;
        return String.format(Locale.US, "%02d'%02d''%03d", minutes, seconds, millis);
    }

    static final class State {
        float rpm;
        float speedKph;
        float stageTimeMs;
        String gear = "N";
        int[] thresholds = new int[]{0, 0, 0};
        boolean redline;
        boolean flashAllowed = true;
        boolean flashOn = true;
        String connectionState = "OFFLINE";
        String endpoint = "";

        State() {
        }

        State(
            float rpm,
            float speedKph,
            float stageTimeMs,
            String gear,
            int[] thresholds,
            boolean redline,
            boolean flashAllowed,
            boolean flashOn,
            String connectionState,
            String endpoint
        ) {
            set(
                rpm,
                speedKph,
                stageTimeMs,
                gear,
                thresholds,
                redline,
                flashAllowed,
                flashOn,
                connectionState,
                endpoint
            );
        }

        void set(
            float rpm,
            float speedKph,
            float stageTimeMs,
            String gear,
            int[] thresholds,
            boolean redline,
            boolean flashAllowed,
            boolean flashOn,
            String connectionState,
            String endpoint
        ) {
            this.rpm = rpm;
            this.speedKph = speedKph;
            this.stageTimeMs = stageTimeMs;
            this.gear = gear == null || gear.isEmpty() ? "N" : gear;
            this.thresholds = thresholds;
            this.redline = redline;
            this.flashAllowed = flashAllowed;
            this.flashOn = flashOn;
            this.connectionState = connectionState;
            this.endpoint = endpoint == null ? "" : endpoint;
        }
    }
}
