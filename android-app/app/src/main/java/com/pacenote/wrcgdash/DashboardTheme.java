package com.pacenote.wrcgdash;

import android.content.Context;
import android.graphics.Color;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class DashboardTheme {
    static final int SCHEMA_VERSION = 1;

    final String id;
    final String name;
    final String description;
    final String author;
    final int background;
    final List<Layer> layers;

    private DashboardTheme(
        String id,
        String name,
        String description,
        String author,
        int background,
        List<Layer> layers
    ) {
        this.id = id;
        this.name = name;
        this.description = description;
        this.author = author;
        this.background = background;
        this.layers = Collections.unmodifiableList(layers);
    }

    static DashboardTheme fromAsset(Context context, String assetPath) throws IOException, JSONException {
        try (InputStream input = context.getAssets().open(assetPath)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) >= 0) output.write(buffer, 0, count);
            return parse(new JSONObject(output.toString(StandardCharsets.UTF_8.name())));
        }
    }

    static DashboardTheme parse(JSONObject root) throws JSONException {
        int schemaVersion = root.getInt("schemaVersion");
        if (schemaVersion != SCHEMA_VERSION) {
            throw new JSONException("不支持的主题格式版本: " + schemaVersion);
        }

        String id = requiredString(root, "id");
        String name = requiredString(root, "name");
        String description = requiredString(root, "description");
        String author = root.optString("author", "");
        Map<String, Integer> palette = parsePalette(root.getJSONObject("palette"));
        int background = resolveColor(requiredString(root, "background"), palette);

        JSONArray layerArray = root.getJSONArray("layers");
        if (layerArray.length() == 0) {
            throw new JSONException("主题至少需要一个图层");
        }
        List<Layer> layers = new ArrayList<>();
        for (int index = 0; index < layerArray.length(); index += 1) {
            layers.add(parseLayer(layerArray.getJSONObject(index), palette));
        }
        return new DashboardTheme(id, name, description, author, background, layers);
    }

    private static Map<String, Integer> parsePalette(JSONObject source) throws JSONException {
        Map<String, Integer> palette = new HashMap<>();
        JSONArray names = source.names();
        if (names == null) throw new JSONException("主题 palette 不能为空");
        for (int index = 0; index < names.length(); index += 1) {
            String name = names.getString(index);
            palette.put(name, Color.parseColor(source.getString(name)));
        }
        return palette;
    }

    private static Layer parseLayer(JSONObject source, Map<String, Integer> palette)
        throws JSONException {
        String type = requiredString(source, "type");
        if ("rect".equals(type)) return RectLayer.parse(source, palette);
        if ("text".equals(type)) return TextLayer.parse(source, palette);
        if ("readout".equals(type)) return ReadoutLayer.parse(source, palette);
        if ("status".equals(type)) return StatusLayer.parse(source, palette);
        throw new JSONException("不支持的主题图层类型: " + type);
    }

    private static int resolveColor(String value, Map<String, Integer> palette)
        throws JSONException {
        Integer named = palette.get(value);
        if (named != null) return named;
        try {
            return Color.parseColor(value);
        } catch (IllegalArgumentException error) {
            throw new JSONException("无法解析主题颜色: " + value);
        }
    }

    private static String requiredString(JSONObject source, String name) throws JSONException {
        String value = source.getString(name);
        if (value.trim().isEmpty()) throw new JSONException(name + " 不能为空");
        return value;
    }

    private static float normalized(JSONObject source, String name) throws JSONException {
        float value = (float) source.getDouble(name);
        if (!Float.isFinite(value) || value < 0f || value > 1f) {
            throw new JSONException(name + " 必须位于 0 到 1");
        }
        return value;
    }

    private static float positive(JSONObject source, String name) throws JSONException {
        float value = (float) source.getDouble(name);
        if (!Float.isFinite(value) || value <= 0f) {
            throw new JSONException(name + " 必须大于 0");
        }
        return value;
    }

    static abstract class Layer {
    }

    enum Activation {
        NONE,
        THRESHOLD,
        REDLINE_FLASH
    }

    static final class RectLayer extends Layer {
        final float x;
        final float y;
        final float width;
        final float height;
        final Activation activation;
        final int thresholdIndex;
        final Integer fill;
        final Integer fillInactive;
        final Integer fillActive;
        final Integer fillRedline;
        final Integer fillRedlineAlt;
        final boolean redlineFlashGated;

        private RectLayer(
            float x,
            float y,
            float width,
            float height,
            Activation activation,
            int thresholdIndex,
            Integer fill,
            Integer fillInactive,
            Integer fillActive,
            Integer fillRedline,
            Integer fillRedlineAlt,
            boolean redlineFlashGated
        ) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.activation = activation;
            this.thresholdIndex = thresholdIndex;
            this.fill = fill;
            this.fillInactive = fillInactive;
            this.fillActive = fillActive;
            this.fillRedline = fillRedline;
            this.fillRedlineAlt = fillRedlineAlt;
            this.redlineFlashGated = redlineFlashGated;
        }

        static RectLayer parse(JSONObject source, Map<String, Integer> palette)
            throws JSONException {
            Activation activation = Activation.NONE;
            int thresholdIndex = 0;
            JSONObject activationSource = source.optJSONObject("activation");
            if (activationSource != null) {
                String activationType = requiredString(activationSource, "type");
                if ("threshold".equals(activationType)) {
                    activation = Activation.THRESHOLD;
                    thresholdIndex = activationSource.getInt("index");
                    if (thresholdIndex < 0 || thresholdIndex > 2) {
                        throw new JSONException("threshold index 必须为 0、1 或 2");
                    }
                } else if ("redline-flash".equals(activationType)) {
                    activation = Activation.REDLINE_FLASH;
                } else {
                    throw new JSONException("不支持的矩形激活方式: " + activationType);
                }
            }
            return new RectLayer(
                normalized(source, "x"),
                normalized(source, "y"),
                normalized(source, "width"),
                normalized(source, "height"),
                activation,
                thresholdIndex,
                optionalColor(source, "fill", palette),
                optionalColor(source, "fillInactive", palette),
                optionalColor(source, "fillActive", palette),
                optionalColor(source, "fillRedline", palette),
                optionalColor(source, "fillRedlineAlt", palette),
                source.optBoolean("redlineFlashGated", false)
            );
        }
    }

    enum Binding {
        RPM,
        SPEED,
        GEAR,
        STAGE_TIME
    }

    enum ValueFormat {
        INTEGER,
        SPEED_3,
        RPM_4,
        STAGE_TIME,
        GEAR
    }

    enum TextAlign {
        LEFT,
        CENTER,
        RIGHT
    }

    enum VerticalMode {
        BASELINE,
        CENTER,
        FIT_HEIGHT
    }

    enum FontStyle {
        CONDENSED_BOLD,
        SANS
    }

    static final class TextLayer extends Layer {
        final Binding binding;
        final ValueFormat format;
        final String prefix;
        final String suffix;
        final float x;
        final float y;
        final float size;
        final TextAlign align;
        final VerticalMode vertical;
        final int color;
        final Integer redlineColor;
        final FontStyle font;
        final float letterSpacing;
        final Integer shadowColor;
        final float shadowRadius;
        final float shadowDy;

        private TextLayer(
            Binding binding,
            ValueFormat format,
            String prefix,
            String suffix,
            float x,
            float y,
            float size,
            TextAlign align,
            VerticalMode vertical,
            int color,
            Integer redlineColor,
            FontStyle font,
            float letterSpacing,
            Integer shadowColor,
            float shadowRadius,
            float shadowDy
        ) {
            this.binding = binding;
            this.format = format;
            this.prefix = prefix;
            this.suffix = suffix;
            this.x = x;
            this.y = y;
            this.size = size;
            this.align = align;
            this.vertical = vertical;
            this.color = color;
            this.redlineColor = redlineColor;
            this.font = font;
            this.letterSpacing = letterSpacing;
            this.shadowColor = shadowColor;
            this.shadowRadius = shadowRadius;
            this.shadowDy = shadowDy;
        }

        static TextLayer parse(JSONObject source, Map<String, Integer> palette)
            throws JSONException {
            JSONObject shadow = source.optJSONObject("shadow");
            return new TextLayer(
                parseBinding(requiredString(source, "binding")),
                parseFormat(requiredString(source, "format")),
                source.optString("prefix", ""),
                source.optString("suffix", ""),
                normalized(source, "x"),
                normalized(source, "y"),
                positive(source, "size"),
                parseAlign(source.optString("align", "center")),
                parseVertical(source.optString("vertical", "baseline")),
                resolveColor(requiredString(source, "color"), palette),
                optionalColor(source, "redlineColor", palette),
                parseFont(source.optString("font", "condensed-bold")),
                (float) source.optDouble("letterSpacing", 0d),
                shadow == null ? null : resolveColor(requiredString(shadow, "color"), palette),
                shadow == null ? 0f : (float) shadow.getDouble("radius"),
                shadow == null ? 0f : (float) shadow.getDouble("dy")
            );
        }
    }

    static final class ReadoutLayer extends Layer {
        final Binding binding;
        final ValueFormat format;
        final float x;
        final float top;
        final float bottom;
        final float valueSize;
        final float labelSize;
        final float gap;
        final int valueColor;
        final int labelColor;
        final String label;
        final FontStyle font;

        private ReadoutLayer(
            Binding binding,
            ValueFormat format,
            float x,
            float top,
            float bottom,
            float valueSize,
            float labelSize,
            float gap,
            int valueColor,
            int labelColor,
            String label,
            FontStyle font
        ) {
            this.binding = binding;
            this.format = format;
            this.x = x;
            this.top = top;
            this.bottom = bottom;
            this.valueSize = valueSize;
            this.labelSize = labelSize;
            this.gap = gap;
            this.valueColor = valueColor;
            this.labelColor = labelColor;
            this.label = label;
            this.font = font;
        }

        static ReadoutLayer parse(JSONObject source, Map<String, Integer> palette)
            throws JSONException {
            float top = normalized(source, "top");
            float bottom = normalized(source, "bottom");
            if (bottom <= top) throw new JSONException("readout bottom 必须大于 top");
            return new ReadoutLayer(
                parseBinding(requiredString(source, "binding")),
                parseFormat(requiredString(source, "format")),
                normalized(source, "x"),
                top,
                bottom,
                positive(source, "valueSize"),
                positive(source, "labelSize"),
                normalized(source, "gap"),
                resolveColor(requiredString(source, "valueColor"), palette),
                resolveColor(requiredString(source, "labelColor"), palette),
                requiredString(source, "label"),
                parseFont(source.optString("font", "condensed-bold"))
            );
        }
    }

    static final class StatusLayer extends Layer {
        final float fontSize;
        final float minFontSizePx;
        final float dotX;
        final float dotY;
        final float dotRadius;
        final int labelColor;
        final int liveColor;
        final int connectingColor;
        final int offlineColor;
        final FontStyle font;

        private StatusLayer(
            float fontSize,
            float minFontSizePx,
            float dotX,
            float dotY,
            float dotRadius,
            int labelColor,
            int liveColor,
            int connectingColor,
            int offlineColor,
            FontStyle font
        ) {
            this.fontSize = fontSize;
            this.minFontSizePx = minFontSizePx;
            this.dotX = dotX;
            this.dotY = dotY;
            this.dotRadius = dotRadius;
            this.labelColor = labelColor;
            this.liveColor = liveColor;
            this.connectingColor = connectingColor;
            this.offlineColor = offlineColor;
            this.font = font;
        }

        static StatusLayer parse(JSONObject source, Map<String, Integer> palette)
            throws JSONException {
            return new StatusLayer(
                positive(source, "fontSize"),
                (float) source.getDouble("minFontSizePx"),
                normalized(source, "dotX"),
                normalized(source, "dotY"),
                normalized(source, "dotRadius"),
                resolveColor(requiredString(source, "labelColor"), palette),
                resolveColor(requiredString(source, "liveColor"), palette),
                resolveColor(requiredString(source, "connectingColor"), palette),
                resolveColor(requiredString(source, "offlineColor"), palette),
                parseFont(source.optString("font", "sans"))
            );
        }
    }

    private static Integer optionalColor(
        JSONObject source,
        String name,
        Map<String, Integer> palette
    ) throws JSONException {
        return source.has(name) ? resolveColor(source.getString(name), palette) : null;
    }

    private static Binding parseBinding(String value) throws JSONException {
        if ("rpm".equals(value)) return Binding.RPM;
        if ("speed".equals(value)) return Binding.SPEED;
        if ("gear".equals(value)) return Binding.GEAR;
        if ("stageTime".equals(value)) return Binding.STAGE_TIME;
        throw new JSONException("不支持的数据绑定: " + value);
    }

    private static ValueFormat parseFormat(String value) throws JSONException {
        if ("integer".equals(value)) return ValueFormat.INTEGER;
        if ("speed3".equals(value)) return ValueFormat.SPEED_3;
        if ("rpm4".equals(value)) return ValueFormat.RPM_4;
        if ("stageTime".equals(value)) return ValueFormat.STAGE_TIME;
        if ("gear".equals(value)) return ValueFormat.GEAR;
        throw new JSONException("不支持的数值格式: " + value);
    }

    private static TextAlign parseAlign(String value) throws JSONException {
        if ("left".equals(value)) return TextAlign.LEFT;
        if ("center".equals(value)) return TextAlign.CENTER;
        if ("right".equals(value)) return TextAlign.RIGHT;
        throw new JSONException("不支持的对齐方式: " + value);
    }

    private static VerticalMode parseVertical(String value) throws JSONException {
        if ("baseline".equals(value)) return VerticalMode.BASELINE;
        if ("center".equals(value)) return VerticalMode.CENTER;
        if ("fit-height".equals(value)) return VerticalMode.FIT_HEIGHT;
        throw new JSONException("不支持的垂直定位方式: " + value);
    }

    private static FontStyle parseFont(String value) throws JSONException {
        if ("condensed-bold".equals(value)) return FontStyle.CONDENSED_BOLD;
        if ("sans".equals(value)) return FontStyle.SANS;
        throw new JSONException("不支持的字体样式: " + value);
    }
}
