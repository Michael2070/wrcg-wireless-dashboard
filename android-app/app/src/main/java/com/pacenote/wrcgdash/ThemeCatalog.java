package com.pacenote.wrcgdash;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class ThemeCatalog {
    private static final String TAG = "ThemeCatalog";
    private static final String CATALOG_ASSET = "themes/catalog.json";

    private final List<DashboardTheme> themes;

    private ThemeCatalog(List<DashboardTheme> themes) {
        this.themes = Collections.unmodifiableList(themes);
    }

    static ThemeCatalog load(Context context) {
        List<DashboardTheme> themes = new ArrayList<>();
        try {
            JSONObject catalog = new JSONObject(readAsset(context, CATALOG_ASSET));
            if (catalog.getInt("schemaVersion") != DashboardTheme.SCHEMA_VERSION) {
                throw new IllegalStateException("主题目录版本不兼容");
            }
            JSONArray files = catalog.getJSONArray("themes");
            for (int index = 0; index < files.length(); index += 1) {
                String assetPath = "themes/" + files.getString(index);
                try {
                    DashboardTheme theme = DashboardTheme.fromAsset(context, assetPath);
                    if (findById(themes, theme.id) != null) {
                        throw new IllegalStateException("重复的主题 ID: " + theme.id);
                    }
                    themes.add(theme);
                } catch (Exception error) {
                    Log.e(TAG, "无法加载内置主题 " + assetPath, error);
                }
            }
        } catch (Exception error) {
            Log.e(TAG, "无法加载主题目录", error);
        }
        if (themes.isEmpty()) {
            throw new IllegalStateException("没有可用的内置主题");
        }
        return new ThemeCatalog(themes);
    }

    List<DashboardTheme> themes() {
        return themes;
    }

    DashboardTheme findById(String id) {
        return findById(themes, id);
    }

    DashboardTheme defaultTheme() {
        return themes.get(0);
    }

    private static DashboardTheme findById(List<DashboardTheme> themes, String id) {
        if (id == null) return null;
        for (DashboardTheme theme : themes) {
            if (id.equals(theme.id)) return theme;
        }
        return null;
    }

    private static String readAsset(Context context, String assetPath) throws Exception {
        try (InputStream input = context.getAssets().open(assetPath)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) >= 0) output.write(buffer, 0, count);
            return output.toString(StandardCharsets.UTF_8.name());
        }
    }
}
