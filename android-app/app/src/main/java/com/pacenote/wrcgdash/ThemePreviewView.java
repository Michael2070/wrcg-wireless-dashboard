package com.pacenote.wrcgdash;

import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.view.View;

final class ThemePreviewView extends View {
    private static final int[] PREVIEW_THRESHOLDS = {3600, 4800, 6100};

    private final DashboardTheme theme;
    private final ThemeRenderer renderer = new ThemeRenderer();
    private final ThemeRenderer.State state = new ThemeRenderer.State(
        6200f,
        142f,
        62_249f,
        "4",
        PREVIEW_THRESHOLDS,
        false,
        true,
        true,
        "LIVE",
        "PREVIEW"
    );

    ThemePreviewView(Context context, DashboardTheme theme) {
        super(context);
        this.theme = theme;
        setBackgroundColor(theme.background);
    }

    ThemePreviewView(Context context) {
        this(context, (AttributeSet) null);
    }

    ThemePreviewView(Context context, AttributeSet attrs) {
        super(context, attrs);
        this.theme = null;
        setBackgroundColor(0xFF050708);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        renderer.draw(canvas, getWidth(), getHeight(), theme, state);
    }
}
