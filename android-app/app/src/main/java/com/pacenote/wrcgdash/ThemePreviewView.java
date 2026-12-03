package com.pacenote.wrcgdash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

final class ThemePreviewView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final int theme;

    ThemePreviewView(Context context) {
        this(context, 0);
    }

    ThemePreviewView(Context context, int theme) {
        super(context);
        this.theme = theme;
        setBackgroundColor(Color.rgb(5, 7, 8));
        text.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float height = getHeight();
        if (width <= 0 || height <= 0) return;
        if (theme == 0) drawBands(canvas, width, height);
        else if (theme == 1) drawAnalog(canvas, width, height);
        else if (theme == 2) drawTelemetryRig(canvas, width, height);
        else drawCoreGear(canvas, width, height);
    }

    private void drawBands(Canvas canvas, float width, float height) {
        int[] colors = {
            Color.rgb(57, 227, 156), Color.rgb(57, 227, 156),
            Color.rgb(255, 197, 78), Color.rgb(255, 197, 78),
            Color.rgb(255, 91, 43), Color.rgb(255, 91, 43)
        };
        for (int index = 0; index < 6; index += 1) {
            paint.setColor(index < 4 ? colors[index] : Color.rgb(16, 22, 25));
            canvas.drawRect(index * width / 6f, 0, (index + 1) * width / 6f, height, paint);
        }
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(height * 0.52f);
        text.setColor(Color.rgb(255, 112, 55));
        canvas.drawText("4", width * 0.5f, height * 0.70f, text);
        text.setTextSize(height * 0.09f);
        text.setColor(Color.WHITE);
        canvas.drawText("142 KM/H", width * 0.5f, height * 0.88f, text);
    }

    private void drawAnalog(Canvas canvas, float width, float height) {
        float radius = Math.min(height * 0.39f, width * 0.22f);
        float cx = width * 0.34f;
        float cy = height * 0.5f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(radius * 0.11f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        RectF ring = new RectF(cx - radius, cy - radius, cx + radius, cy + radius);
        paint.setColor(Color.rgb(20, 25, 29));
        canvas.drawArc(ring, 135f, 270f, false, paint);
        paint.setColor(Color.rgb(57, 227, 156));
        canvas.drawArc(ring, 135f, 80f, false, paint);
        paint.setColor(Color.rgb(255, 197, 78));
        canvas.drawArc(ring, 215f, 45f, false, paint);
        paint.setColor(Color.rgb(255, 48, 72));
        canvas.drawArc(ring, 260f, 145f, false, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.rgb(255, 91, 43));
        double angle = Math.toRadians(300);
        path.reset();
        path.moveTo(cx + (float) Math.cos(angle) * radius * 0.76f,
            cy + (float) Math.sin(angle) * radius * 0.76f);
        path.lineTo(cx - (float) Math.sin(angle) * radius * 0.035f,
            cy + (float) Math.cos(angle) * radius * 0.035f);
        path.lineTo(cx + (float) Math.sin(angle) * radius * 0.035f,
            cy - (float) Math.cos(angle) * radius * 0.035f);
        path.close();
        canvas.drawPath(path, paint);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(radius * 0.34f);
        text.setColor(Color.WHITE);
        canvas.drawText("4", cx, cy + radius * 0.5f, text);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(height * 0.23f);
        canvas.drawText("142", width * 0.76f, height * 0.53f, text);
        text.setTextSize(height * 0.07f);
        text.setColor(Color.rgb(136, 147, 153));
        canvas.drawText("KM/H", width * 0.76f, height * 0.66f, text);
    }

    private void drawTelemetryRig(Canvas canvas, float width, float height) {
        float left = width * 0.09f;
        float right = width * 0.91f;
        float top = height * 0.10f;
        float barHeight = height * 0.07f;
        int bulbs = 12;
        float cell = (right - left) / bulbs;
        float radius = Math.min(barHeight * 0.40f, cell * 0.30f);
        for (int index = 0; index < bulbs; index += 1) {
            float cx = left + cell * (index + 0.5f);
            paint.setColor(index < 8 ? Color.rgb(57, 227, 156) : index < 10
                ? Color.rgb(255, 197, 78) : Color.rgb(255, 72, 88));
            canvas.drawCircle(cx, top + barHeight * 0.5f, radius, paint);
        }
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(height * 0.34f);
        text.setColor(Color.rgb(255, 91, 43));
        canvas.drawText("4", width * 0.5f, height * 0.53f, text);
        text.setTextSize(height * 0.085f);
        text.setColor(Color.WHITE);
        canvas.drawText("142 KM/H", width * 0.5f, height * 0.73f, text);
        paint.setColor(Color.rgb(25, 32, 35));
        canvas.drawRoundRect(new RectF(width * 0.29f, height * 0.82f,
            width * 0.71f, height * 0.87f), height * 0.025f, height * 0.025f, paint);
        paint.setColor(Color.rgb(255, 72, 88));
        canvas.drawRoundRect(new RectF(width * 0.42f, height * 0.82f,
            width * 0.5f, height * 0.87f), height * 0.025f, height * 0.025f, paint);
        paint.setColor(Color.rgb(57, 227, 156));
        canvas.drawRoundRect(new RectF(width * 0.5f, height * 0.82f,
            width * 0.65f, height * 0.87f), height * 0.025f, height * 0.025f, paint);
        drawWheel(canvas, width * 0.22f, height * 0.41f, height, true);
        drawWheel(canvas, width * 0.78f, height * 0.41f, height, true);
        drawWheel(canvas, width * 0.22f, height * 0.70f, height, false);
        drawWheel(canvas, width * 0.78f, height * 0.70f, height, false);
    }

    private void drawCoreGear(Canvas canvas, float width, float height) {
        paint.setColor(Color.rgb(57, 227, 156));
        float sideBottom = height * 0.62651f;
        float coreBottom = height * 0.74871f;
        canvas.drawRect(0f, 0f, width * 0.15078f, sideBottom, paint);
        canvas.drawRect(width * 0.84922f, 0f, width, sideBottom, paint);
        paint.setColor(Color.rgb(255, 197, 78));
        canvas.drawRect(width * 0.15078f, 0f, width * 0.30234f, sideBottom, paint);
        canvas.drawRect(width * 0.69766f, 0f, width * 0.84922f, sideBottom, paint);
        paint.setColor(Color.rgb(255, 48, 72));
        canvas.drawRect(width * 0.30234f, 0f, width * 0.69766f, coreBottom, paint);

        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(height * 0.57f);
        text.setColor(Color.WHITE);
        canvas.drawText("A", width * 0.5f, height * 0.455f, text);

        drawCoreReadout(canvas, width * 0.145f, sideBottom, height, "8000", "RPM", height * 0.14f);
        drawCoreReadout(canvas, width * 0.852f, sideBottom, height, "142", "KM/H", height * 0.14f);
        drawCoreReadout(
            canvas,
            width * 0.5f,
            coreBottom,
            height,
            "00'00''000",
            "STAGE TIME",
            height * 0.113f
        );
    }

    private void drawCoreReadout(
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
        text.setColor(Color.WHITE);
        canvas.drawText(value, centerX, valueBaseline, text);
        text.setTextSize(labelSize);
        text.setColor(Color.rgb(136, 147, 153));
        canvas.drawText(label, centerX, labelBaseline, text);
    }

    private void drawWheel(Canvas canvas, float cx, float cy, float height, boolean front) {
        canvas.save();
        canvas.rotate(front ? -14f : 0f, cx, cy);
        paint.setColor(Color.rgb(57, 227, 156));
        RectF tire = new RectF(cx - height * 0.035f, cy - height * 0.085f,
            cx + height * 0.035f, cy + height * 0.085f);
        canvas.drawRoundRect(tire, height * 0.022f, height * 0.022f, paint);
        paint.setColor(Color.rgb(12, 18, 21));
        RectF rim = new RectF(cx - height * 0.017f, cy - height * 0.050f,
            cx + height * 0.017f, cy + height * 0.050f);
        canvas.drawRoundRect(rim, height * 0.012f, height * 0.012f, paint);
        canvas.restore();
        text.setTextSize(height * 0.060f);
        text.setColor(Color.WHITE);
        text.setTextAlign(cx < getWidth() / 2f ? Paint.Align.RIGHT : Paint.Align.LEFT);
        canvas.drawText("138", cx + (cx < getWidth() / 2f ? -height * 0.065f : height * 0.065f), cy, text);
    }
}
