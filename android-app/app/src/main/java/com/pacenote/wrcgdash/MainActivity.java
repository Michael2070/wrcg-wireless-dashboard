package com.pacenote.wrcgdash;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import android.os.SystemClock;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;

@SuppressLint({"SetTextI18n", "SourceLockedOrientationActivity"})
public final class MainActivity extends Activity implements TelemetryClient.Listener {
    private static final String PREFS = "wrcg_dashboard";
    private static final String PREF_SERVER = "server_url";
    private static final String PREF_THEME = "theme";
    private static final String PREF_BAND_1 = "band_threshold_1";
    private static final String PREF_BAND_2 = "band_threshold_2";
    private static final String PREF_BAND_3 = "band_threshold_3";
    private static final String PREF_REDLINE = "redline_threshold";
    private static final String PREF_FLASH = "redline_flash";
    private static final String PREF_NO_FLASH_FIFTH = "no_flash_5";
    private static final String PREF_NO_FLASH_SIXTH = "no_flash_6";
    private static final String PREF_EXPERIMENT_STAGE_LENGTH = "experiment_stage_length";
    private static final String PREF_EXPERIMENT_STAGE_FINISH = "experiment_stage_finish";
    private static final String PREF_SIM_WHEEL_SLIP = "sim_wheel_slip";
    private static final String PREF_SIM_WHEEL_AIR = "sim_wheel_air";
    private static final String DEFAULT_SERVER = "";
    private static final int DEFAULT_BAND_1 = 3600;
    private static final int DEFAULT_BAND_2 = 4800;
    private static final int DEFAULT_BAND_3 = 6100;
    private static final int DEFAULT_REDLINE = 7000;
    private static final float PAGE_DEPTH_SCALE = 0.94f;
    private static final long PAGE_ENTER_DURATION = 320L;
    private static final long PAGE_EXIT_DURATION = 280L;
    private static final String REPOSITORY_URL =
        "https://github.com/Michael2070/wrcg-wireless-dashboard";

    private static final int BACKGROUND = Color.rgb(5, 7, 8);
    private static final int ORANGE = Color.rgb(255, 91, 43);
    private static final int TEXT_MAIN = Color.rgb(236, 241, 244);
    private static final int TEXT_MUTED = Color.rgb(140, 151, 157);
    private static final int GLASS_NEUTRAL = Color.rgb(150, 162, 170);
    private static final String[] THEME_NAMES = {
        "06 · 汇聚转速",
        "APEX · 指针仪表",
        "RIG · 轮胎遥测",
        "CORE · 中央挡位"
    };
    private static final String[] THEME_DESCRIPTIONS = {
        "全屏六柱转速与超大挡位",
        "分支收录的 270° 指针式仪表",
        "上置转速灯条与四轮状态",
        "横向转速灯带与红色挡位核心区"
    };

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final List<Long> latencySamples = new ArrayList<>();

    private DashboardView dashboard;
    private TelemetryClient client;
    private SharedPreferences preferences;
    private TrustedServerStore trustedServerStore;
    private TrustedServerDiscovery trustedServerDiscovery;
    private String serverUrl;
    private PairingInvite pendingPairingInvite;
    private String pendingManualCode = "";
    private String pendingServerUrl;
    private FrameLayout root;
    private FrameLayout settingsPanel;
    private FrameLayout themePanel;
    private View settingsHome;
    private View activeSubpage;
    private final List<View> settingsPageStack = new ArrayList<>();
    private EditText serverInput;
    private EditText manualCodeInput;
    private TextView connectionStatusView;
    private TextView latencyStatusView;
    private OnBackInvokedCallback settingsBackCallback;
    private OnBackInvokedCallback themeBackCallback;
    private OnBackInvokedCallback defaultBackCallback;
    private boolean settingsVisible;
    private boolean settingsTransitioning;
    private boolean latencyCheckActive;
    private boolean themeSelectionVisible;
    private boolean previewingTheme;
    private boolean previewClosing;
    private boolean immersiveLayout;
    private Boolean appliedImmersiveMode;
    private int previewTheme;
    private long previewStartedAt;
    private String lastConnectionState = "尚未连接";
    private long lastLatencyMs = -1L;

    private View homeView;
    private EditText homeAddressInput;
    private EditText homeManualCodeInput;
    private TextView homeStatus;
    private TextView homeStatusDetail;
    private boolean dashboardVisible;

    private final Runnable previewFrameRunnable = new Runnable() {
        @Override
        public void run() {
            if (!previewingTheme) return;
            float elapsed = (SystemClock.uptimeMillis() - previewStartedAt) / 1000f;
            float phase = (elapsed % 10f) / 10f;
            float speed = 42f + phase * 146f + (float) Math.sin(elapsed * 5.4) * 2.2f;
            float rpm = 2600f + phase * 5200f + (float) Math.sin(elapsed * 9.7) * 90f;
            float steering = (float) Math.sin(elapsed * 1.35) * 0.82f;
            float[] wheels = {
                speed + (float) Math.sin(elapsed * 8.1) * 4.5f,
                speed + (float) Math.sin(elapsed * 7.7) * 4.1f,
                phase > 0.70f ? speed * 0.76f : speed + (float) Math.sin(elapsed * 9.4) * 2.5f,
                phase > 0.83f ? 0f : speed + (float) Math.sin(elapsed * 8.8) * 3f
            };
            dashboard.setTelemetry(new TelemetryFrame(
                speed,
                rpm,
                8000f,
                String.valueOf(Math.max(1, Math.min(6, 1 + (int) (phase * 6)))),
                phase < 0.92f ? 0.92f : 0.18f,
                phase > 0.93f ? 0.62f : 0f,
                0f,
                steering,
                wheels,
                12_500f + elapsed * 1000f,
                Math.min(0.99f, elapsed / 80f),
                0.1f,
                6.249f
            ));
            uiHandler.postDelayed(this, 50L);
        }
    };

    private final Runnable latencyHeartbeat = new Runnable() {
        @Override
        public void run() {
            if (client != null && !latencyCheckActive) client.ping();
            uiHandler.postDelayed(this, 3000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);

        preferences = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        trustedServerStore = new TrustedServerStore(this);
        serverUrl = preferences.getString(PREF_SERVER, null);

        dashboard = new DashboardView(this);
        applyDashboardSettings();
        dashboard.setVisibility(View.GONE);

        root = new FrameLayout(this);
        root.setBackgroundColor(BACKGROUND);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (immersiveLayout) {
                view.setPadding(0, 0, 0, 0);
            } else if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets safe = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                );
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            } else {
                view.setPadding(
                    insets.getSystemWindowInsetLeft(),
                    insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(),
                    insets.getSystemWindowInsetBottom()
                );
            }
            return insets;
        });
        root.addView(dashboard, fullScreenParams());

        homeView = buildHome();
        root.addView(homeView, fullScreenParams());

        settingsPanel = buildSettingsShell();
        settingsPanel.setVisibility(View.GONE);
        root.addView(settingsPanel, fullScreenParams());

        themePanel = buildThemeShell();
        themePanel.setVisibility(View.GONE);
        root.addView(themePanel, fullScreenParams());
        setContentView(root);

        updateHomeStatus("尚未连接", serverUrl == null ? "请填写电脑的局域网地址" : "上次连接：" + serverUrl);
        applyImmersive(false);
        trustedServerDiscovery = new TrustedServerDiscovery(
            this,
            trustedServerStore,
            this::onTrustedServerFound
        );

        if (getIntent().getBooleanExtra("open_settings", false)) {
            uiHandler.postDelayed(this::openSettings, 350L);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.getBooleanExtra("open_settings", false)) openSettings();
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyImmersive(dashboardVisible || previewingTheme);
        if (!dashboardVisible) startTrustedDiscovery();
    }

    @Override
    protected void onPause() {
        stopTrustedDiscovery();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacksAndMessages(null);
        unregisterSettingsBack();
        unregisterThemeBack();
        unregisterDefaultBack();
        stopTrustedDiscovery();
        if (client != null) client.shutdown();
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersive(dashboardVisible || previewingTheme);
    }

    // ------------------------------------------------------------------
    // 竖屏主页
    // ------------------------------------------------------------------

    private View buildHome() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        GradientDrawable background = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.rgb(12, 16, 20), BACKGROUND}
        );
        scroll.setBackground(background);
        scroll.setClipToPadding(false);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(22), dp(54), dp(22), dp(30));
        scroll.addView(column, new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        TextView kicker = new TextView(this);
        kicker.setText("PACENOTE");
        kicker.setTextSize(12);
        kicker.setLetterSpacing(0.32f);
        kicker.setTextColor(ORANGE);
        kicker.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        column.addView(kicker);

        TextView title = new TextView(this);
        title.setText("WRCG 无线仪表");
        title.setTextSize(30);
        title.setTextColor(TEXT_MAIN);
        title.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        titleParams.topMargin = dp(6);
        column.addView(title, titleParams);

        column.addView(buildAddressCard(), cardLayoutParams(22));

        TextView launch = createGlassButton("进入仪表盘", true);
        launch.setTextSize(17);
        launch.setOnClickListener(view -> enterDashboard());
        column.addView(launch, cardLayoutParams(24));

        TextView themesButton = createGlassButton("表盘主题", false);
        themesButton.setOnClickListener(view -> openThemeSelection());
        column.addView(themesButton, cardLayoutParams(10));

        TextView settingsButton = createGlassButton("设置", false);
        settingsButton.setOnClickListener(view -> openSettings());
        column.addView(settingsButton, cardLayoutParams(10));

        homeStatus = new TextView(this);
        homeStatus.setTextSize(13);
        homeStatus.setTextColor(TEXT_MAIN);
        homeStatus.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        statusParams.topMargin = dp(26);
        column.addView(homeStatus, statusParams);

        homeStatusDetail = new TextView(this);
        homeStatusDetail.setTextSize(12);
        homeStatusDetail.setTextColor(TEXT_MUTED);
        homeStatusDetail.setLineSpacing(0, 1.2f);
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        detailParams.topMargin = dp(4);
        column.addView(homeStatusDetail, detailParams);

        return scroll;
    }

    private View buildAddressCard() {
        LinearLayout card = createCard();

        TextView label = new TextView(this);
        label.setText("电脑局域网地址");
        label.setTextSize(12);
        label.setTextColor(TEXT_MUTED);
        label.setLetterSpacing(0.12f);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        card.addView(label);

        homeAddressInput = new EditText(this);
        homeAddressInput.setSingleLine(true);
        homeAddressInput.setBackground(null);
        homeAddressInput.setHint("192.168.1.100:8787");
        homeAddressInput.setHintTextColor(Color.rgb(88, 98, 104));
        homeAddressInput.setTextColor(TEXT_MAIN);
        homeAddressInput.setTextSize(20);
        homeAddressInput.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        homeAddressInput.setInputType(
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
        );
        homeAddressInput.setPadding(0, dp(10), 0, dp(8));
        if (serverUrl != null && !serverUrl.isEmpty()) {
            homeAddressInput.setText(serverUrl);
        }
        card.addView(homeAddressInput);

        TextView tokenLabel = new TextView(this);
        tokenLabel.setText("六位验证令牌");
        tokenLabel.setTextSize(12);
        tokenLabel.setTextColor(TEXT_MUTED);
        tokenLabel.setLetterSpacing(0.12f);
        tokenLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        LinearLayout.LayoutParams tokenLabelParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        tokenLabelParams.topMargin = dp(8);
        card.addView(tokenLabel, tokenLabelParams);

        homeManualCodeInput = new EditText(this);
        homeManualCodeInput.setSingleLine(true);
        homeManualCodeInput.setBackground(null);
        homeManualCodeInput.setHint("仅手动连接时需要");
        homeManualCodeInput.setHintTextColor(Color.rgb(88, 98, 104));
        homeManualCodeInput.setTextColor(TEXT_MAIN);
        homeManualCodeInput.setTextSize(18);
        homeManualCodeInput.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        homeManualCodeInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        homeManualCodeInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        homeManualCodeInput.setPadding(0, dp(7), 0, dp(8));
        card.addView(homeManualCodeInput);

        View divider = new View(this);
        divider.setBackgroundColor(Color.argb(40, 255, 255, 255));
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            Math.max(1, dp(1))
        );
        card.addView(divider, dividerParams);

        TextView scan = createGlassButton("扫码连接", false);
        scan.setOnClickListener(view -> startQrScan());
        LinearLayout.LayoutParams scanParams = cardLayoutParams(12);
        scan.setPadding(dp(16), dp(13), dp(16), dp(13));
        card.addView(scan, scanParams);

        TextView hint = new TextView(this);
        hint.setText("扫码会自动安全配对；手动连接需填写电脑端显示的六位令牌");
        hint.setTextSize(11);
        hint.setTextColor(Color.rgb(120, 131, 137));
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        hintParams.topMargin = dp(9);
        card.addView(hint, hintParams);
        return card;
    }

    private void startQrScan() {
        hideKeyboard();
        new IntentIntegrator(this)
            .setCaptureActivity(PortraitCaptureActivity.class)
            .setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
            .setPrompt("扫描电脑端的 WRCG 连接二维码")
            .setBeepEnabled(false)
            .setOrientationLocked(true)
            .initiateScan();
    }

    private static PairingInvite parsePairingQr(String payload) {
        try {
            Uri uri = Uri.parse(payload.trim());
            if (!"wrcg".equalsIgnoreCase(uri.getScheme())
                || !"connect".equalsIgnoreCase(uri.getHost())) {
                return null;
            }
            String url = normalizeServerUrl(uri.getQueryParameter("url"));
            String pairId = uri.getQueryParameter("id");
            String pairingKey = uri.getQueryParameter("key");
            String serverId = uri.getQueryParameter("serverId");
            String serverName = uri.getQueryParameter("server");
            if (url == null || pairId == null || pairId.length() < 16
                || pairingKey == null || pairingKey.length() < 40
                || serverId == null || serverId.length() < 16) {
                return null;
            }
            return new PairingInvite(
                url,
                pairId,
                pairingKey,
                serverId,
                serverName == null ? "WRCG 电脑端" : serverName
            );
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        IntentResult result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data);
        if (result == null) {
            super.onActivityResult(requestCode, resultCode, data);
            return;
        }
        String payload = result.getContents();
        if (payload == null) return;
        PairingInvite invite = parsePairingQr(payload);
        if (invite == null) {
            Toast.makeText(this, "二维码版本无效，请刷新电脑端连接页后重试", Toast.LENGTH_LONG).show();
            return;
        }
        pendingPairingInvite = invite;
        pendingManualCode = "";
        pendingServerUrl = invite.wsUrl;
        homeAddressInput.setText(invite.wsUrl);
        if (homeManualCodeInput != null) homeManualCodeInput.setText("");
        launchDashboard(invite.wsUrl);
    }

    private void enterDashboard() {
        String raw = homeAddressInput == null ? "" : homeAddressInput.getText().toString();
        String normalized = normalizeServerUrl(raw);
        if (normalized == null) {
            Toast.makeText(this, "请填写电脑的局域网地址，例如 192.168.1.100", Toast.LENGTH_SHORT).show();
            shake(homeAddressInput);
            return;
        }
        TrustedServerRecord trusted = trustedServerStore.findByUrl(normalized);
        String token = homeManualCodeInput == null
            ? ""
            : homeManualCodeInput.getText().toString().trim();
        if (trusted == null && !token.matches("\\d{6}")) {
            Toast.makeText(this, "首次手动连接请输入电脑端显示的六位验证令牌", Toast.LENGTH_LONG).show();
            shake(homeManualCodeInput);
            return;
        }
        pendingPairingInvite = null;
        pendingManualCode = trusted == null ? token : "";
        pendingServerUrl = normalized;
        hideKeyboard();
        launchDashboard(normalized);
    }

    private void launchDashboard(String normalized) {
        serverUrl = normalized;
        preferences.edit().putString(PREF_SERVER, normalized).apply();
        if (homeAddressInput != null) homeAddressInput.setText(normalized);
        dashboard.setPreviewMode(false);
        applyDashboardSettings();
        connectPending();
        updateHomeStatus("正在连接 " + hostLabel(normalized), normalized);

        dashboardVisible = true;
        stopTrustedDiscovery();
        registerDefaultBack();
        homeView.setVisibility(View.GONE);
        dashboard.setVisibility(View.VISIBLE);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        applyImmersive(true);
        if (homeManualCodeInput != null) homeManualCodeInput.setText("");
    }

    private void exitDashboard() {
        dashboardVisible = false;
        dashboard.setPreviewMode(false);
        dashboard.setVisibility(View.GONE);
        homeView.setVisibility(View.VISIBLE);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        applyImmersive(false);
        unregisterDefaultBack();
        if (client != null) {
            client.shutdown();
            client = null;
        }
        pendingPairingInvite = null;
        pendingManualCode = "";
        pendingServerUrl = null;
        updateHomeStatus("等待连接", "正在寻找可信电脑");
        startTrustedDiscovery();
    }

    private void updateHomeStatus(String title, String detail) {
        if (homeStatus != null) homeStatus.setText(title);
        if (homeStatusDetail != null) homeStatusDetail.setText(detail == null ? "" : detail);
    }

    private void startTrustedDiscovery() {
        if (trustedServerDiscovery != null) trustedServerDiscovery.start();
    }

    private void stopTrustedDiscovery() {
        if (trustedServerDiscovery != null) trustedServerDiscovery.stop();
    }

    private void onTrustedServerFound(TrustedServerRecord trusted, String discoveredUrl) {
        if (dashboardVisible || settingsVisible || themeSelectionVisible || previewingTheme) return;
        TrustedServerRecord updated = trusted.withEndpoint(discoveredUrl);
        trustedServerStore.save(updated);
        pendingPairingInvite = null;
        pendingManualCode = "";
        pendingServerUrl = discoveredUrl;
        updateHomeStatus("发现可信电脑", trusted.serverName + " · 正在无感连接");
        launchDashboard(discoveredUrl);
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus == null) return;
        InputMethodManager manager = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (manager != null) manager.hideSoftInputFromWindow(focus.getWindowToken(), 0);
    }

    private void shake(View view) {
        if (view == null) return;
        view.animate().cancel();
        view.setTranslationX(0f);
        view.animate()
            .translationX(dp(9))
            .setDuration(60L)
            .withEndAction(() -> view.animate()
                .translationX(-dp(9))
                .setDuration(60L)
                .withEndAction(() -> view.animate()
                    .translationX(0f)
                    .setDuration(60L)
                    .start())
                .start())
            .start();
    }

    // ------------------------------------------------------------------
    // 毛玻璃控件
    // ------------------------------------------------------------------

    private TextView createGlassButton(String label, boolean primary) {
        TextView button = new TextView(this);
        button.setText(label);
        button.setTextSize(primary ? 16 : 14);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(TEXT_MAIN);
        button.setGravity(Gravity.CENTER);
        button.setClickable(true);
        button.setFocusable(true);
        int tint = primary ? ORANGE : GLASS_NEUTRAL;
        button.setBackground(new GlassDrawable(dp(18), tint, dp(1.2f), primary ? 108 : 60));
        button.setPadding(dp(18), dp(17), dp(18), dp(17));
        if (primary) {
            button.setShadowLayer(dp(18), 0f, dp(6), Color.argb(110, 255, 91, 43));
        }
        applyPressFeedback(button);
        return button;
    }

    private void applyPressFeedback(View view) {
        final boolean[] clickAllowed = {false};
        view.setOnTouchListener((target, event) -> {
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    clickAllowed[0] = true;
                    target.setPressed(true);
                    target.animate().cancel();
                    target.animate()
                        .scaleX(0.96f)
                        .scaleY(0.96f)
                        .setDuration(90L)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
                    break;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (
                        clickAllowed[0]
                        && !isPointInside(target, event.getX(), event.getY(), dp(28))
                    ) {
                        clickAllowed[0] = false;
                        target.setPressed(false);
                        restorePressScale(target, 120L);
                    }
                    break;
                case android.view.MotionEvent.ACTION_UP:
                    boolean shouldClick = clickAllowed[0]
                        && isPointInside(target, event.getX(), event.getY(), dp(28));
                    clickAllowed[0] = false;
                    target.setPressed(false);
                    restorePressScale(target, shouldClick ? 190L : 120L);
                    if (shouldClick) target.performClick();
                    return true;
                case android.view.MotionEvent.ACTION_CANCEL:
                    clickAllowed[0] = false;
                    target.setPressed(false);
                    restorePressScale(target, 120L);
                    return true;
                default:
                    break;
            }
            return true;
        });
    }

    private static boolean isPointInside(View view, float x, float y, int extraSlopPx) {
        return x >= -extraSlopPx
            && y >= -extraSlopPx
            && x <= view.getWidth() + extraSlopPx
            && y <= view.getHeight() + extraSlopPx;
    }

    private void restorePressScale(View target, long duration) {
        target.animate().cancel();
        target.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(duration)
            .setInterpolator(new OvershootInterpolator(2.4f))
            .start();
    }

    // ------------------------------------------------------------------
    // 设置面板
    // ------------------------------------------------------------------

    private FrameLayout buildSettingsShell() {
        FrameLayout panel = new FrameLayout(this);
        panel.setBackgroundColor(Color.rgb(7, 10, 12));
        settingsHome = buildSettingsHome();
        panel.addView(settingsHome, fullScreenParams());
        return panel;
    }

    private View buildSettingsHome() {
        LinearLayout page = buildPageShell("设置");
        LinearLayout content = (LinearLayout) page.findViewWithTag("content");

        addNavigationRow(content, "转数与效果", this::openEffectsPage);
        addNavigationRow(content, "连接设置", this::openConnectionPage);
        addNavigationRow(content, "延迟检查", this::openLatencyPage);
        addNavigationRow(content, "实验性功能", this::openExperimentalPage);
        addNavigationRow(content, "模拟数据", this::openSimulationPage);
        addNavigationRow(content, "开发者功能", this::openDeveloperPage);

        addSectionTitle(content, "关于");
        TextView about = createHelp(
            "PACENOTE WRCG 1.1.0-beta\n"
                + "原生 Android Canvas 无线拉力仪表\n\n"
                + "开发者：Michael2070\n"
                + "主题贡献者：jhon326"
        );
        TextView repository = createHelp("GitHub 仓库");
        repository.setTextColor(ORANGE);
        repository.setClickable(true);
        repository.setFocusable(true);
        repository.setOnClickListener(view -> {
            Intent browser = new Intent(Intent.ACTION_VIEW, Uri.parse(REPOSITORY_URL));
            startActivity(browser);
        });
        LinearLayout aboutCard = createCard();
        aboutCard.addView(about);
        aboutCard.addView(repository);
        content.addView(aboutCard);
        return page;
    }

    private LinearLayout buildPageShell(String title) {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Color.rgb(7, 10, 12));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18), dp(7), dp(18), dp(7));
        page.addView(header, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(58)
        ));

        TextView heading = new TextView(this);
        heading.setText(title);
        heading.setTextSize(24);
        heading.setTextColor(Color.WHITE);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setPadding(dp(2), dp(2), 0, 0);
        header.addView(heading, new LinearLayout.LayoutParams(
            0,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            1f
        ));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        page.addView(scroll, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ));

        LinearLayout content = new LinearLayout(this);
        content.setTag("content");
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), 0, dp(20), dp(26));
        scroll.addView(content, new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        return page;
    }

    private void addNavigationRow(LinearLayout parent, String title, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(17), 0, dp(14), 0);
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(view -> action.run());
        row.setBackground(new GlassDrawable(dp(14), GLASS_NEUTRAL, dp(1f), 48));
        applyPressFeedback(row);

        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextSize(17);
        titleView.setTextColor(Color.rgb(229, 235, 237));
        row.addView(titleView, new LinearLayout.LayoutParams(
            0,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            1f
        ));
        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextSize(28);
        arrow.setTextColor(ORANGE);
        row.addView(arrow);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(57)
        );
        params.topMargin = dp(9);
        parent.addView(row, params);
    }

    private FrameLayout buildThemeShell() {
        FrameLayout panel = new FrameLayout(this);
        panel.setBackgroundColor(BACKGROUND);
        panel.addView(buildThemeSelectionPage(), fullScreenParams());
        return panel;
    }

    private View buildThemeSelectionPage() {
        LinearLayout page = buildPageShell("表盘主题");
        LinearLayout content = (LinearLayout) page.findViewWithTag("content");
        content.addView(createHelp("点击主题标题或预览图，进入与仪表盘一致的全屏横屏模拟预览。"));

        int selected = preferences.getInt(PREF_THEME, 0);
        for (int index = 0; index < THEME_NAMES.length; index += 1) {
            final int themeIndex = index;
            LinearLayout card = createCard();

            ThemePreviewView preview = new ThemePreviewView(this, index);
            preview.setOnClickListener(view -> startThemePreview(themeIndex));
            LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(176)
            );
            previewParams.bottomMargin = dp(10);
            card.addView(preview, previewParams);

            TextView title = new TextView(this);
            title.setText(THEME_NAMES[index]);
            title.setTextSize(20);
            title.setTextColor(TEXT_MAIN);
            title.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
            title.setOnClickListener(view -> startThemePreview(themeIndex));
            card.addView(title);

            TextView description = new TextView(this);
            description.setText(THEME_DESCRIPTIONS[index]);
            description.setTextSize(12);
            description.setTextColor(TEXT_MUTED);
            description.setPadding(0, dp(4), 0, dp(10));
            card.addView(description);

            TextView action = createGlassButton(selected == index ? "当前主题" : "使用此主题", selected == index);
            action.setEnabled(selected != index);
            action.setOnClickListener(view -> {
                preferences.edit().putInt(PREF_THEME, themeIndex).apply();
                applyDashboardSettings();
                Toast.makeText(this, "已切换到 " + THEME_NAMES[themeIndex], Toast.LENGTH_SHORT).show();
                closeThemeSelection();
            });
            card.addView(action, cardLayoutParams(4));
            content.addView(card);
        }
        return page;
    }

    private void openThemeSelection() {
        if (themeSelectionVisible || settingsVisible || dashboardVisible || previewingTheme) return;
        themeSelectionVisible = true;
        themePanel.removeAllViews();
        themePanel.addView(buildThemeSelectionPage(), fullScreenParams());
        themePanel.bringToFront();
        themePanel.animate().cancel();
        prepareDepthLayer(homeView);
        themePanel.setVisibility(View.VISIBLE);
        themePanel.setTranslationX(Math.max(root.getWidth(), dp(600)));
        homeView.animate()
            .scaleX(PAGE_DEPTH_SCALE)
            .scaleY(PAGE_DEPTH_SCALE)
            .setDuration(PAGE_ENTER_DURATION)
            .setInterpolator(new DecelerateInterpolator())
            .start();
        themePanel.animate()
            .translationX(0f)
            .setDuration(PAGE_ENTER_DURATION)
            .setInterpolator(new DecelerateInterpolator())
            .start();
        registerThemeBack();
        registerDefaultBack();
        applyImmersive(false);
    }

    private void closeThemeSelection() {
        if (!themeSelectionVisible || previewingTheme) return;
        unregisterThemeBack();
        themeSelectionVisible = false;
        themePanel.animate().cancel();
        prepareDepthLayer(homeView);
        homeView.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(PAGE_EXIT_DURATION)
            .setInterpolator(new DecelerateInterpolator())
            .start();
        themePanel.animate()
            .translationX(Math.max(root.getWidth(), dp(600)))
            .setDuration(PAGE_EXIT_DURATION)
            .setInterpolator(new AccelerateInterpolator())
            .withEndAction(() -> {
                themePanel.setVisibility(View.GONE);
                resetDepthLayer(homeView);
                unregisterDefaultBack();
            })
            .start();
    }

    private void startThemePreview(int themeIndex) {
        if (previewingTheme) return;
        unregisterThemeBack();
        previewingTheme = true;
        previewClosing = false;
        previewTheme = themeIndex;
        themePanel.setVisibility(View.GONE);
        homeView.setVisibility(View.GONE);
        dashboard.setVisibility(View.VISIBLE);
        dashboard.setPreviewMode(true);
        applyDashboardSettings(themeIndex);
        dashboard.setEndpoint("主题预览");
        dashboard.setConnectionState("PREVIEW", THEME_NAMES[themeIndex]);
        previewStartedAt = SystemClock.uptimeMillis();
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        applyImmersive(true);
        uiHandler.removeCallbacks(previewFrameRunnable);
        uiHandler.post(previewFrameRunnable);
    }

    private void exitThemePreview() {
        if (!previewingTheme || previewClosing) return;
        previewClosing = true;
        uiHandler.removeCallbacks(previewFrameRunnable);
        dashboard.animate().cancel();
        dashboard.animate()
            .translationX(Math.max(dashboard.getWidth(), dp(600)))
            .setDuration(220L)
            .setInterpolator(new AccelerateInterpolator())
            .withEndAction(() -> {
                previewingTheme = false;
                previewClosing = false;
                dashboard.setPreviewMode(false);
                dashboard.setVisibility(View.GONE);
                dashboard.setTranslationX(0f);
                homeView.setVisibility(View.VISIBLE);
                themePanel.bringToFront();
                themePanel.setVisibility(View.VISIBLE);
                themeSelectionVisible = true;
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                applyImmersive(false);
                applyDashboardSettings();
                registerThemeBack();
            })
            .start();
    }

    private void openEffectsPage() {
        LinearLayout page = buildPageShell("转数与效果");
        LinearLayout content = (LinearLayout) page.findViewWithTag("content");
        content.addView(createHelp("表盘按阈值着色：绿 → 黄 → 橙 → 红，红转时表盘与指针爆闪。"));

        ThresholdControl outer = addThresholdControl(
            content, "绿色区结束", preferences.getInt(PREF_BAND_1, DEFAULT_BAND_1)
        );
        ThresholdControl middle = addThresholdControl(
            content, "黄色区结束", preferences.getInt(PREF_BAND_2, DEFAULT_BAND_2)
        );
        ThresholdControl inner = addThresholdControl(
            content, "橙色区结束", preferences.getInt(PREF_BAND_3, DEFAULT_BAND_3)
        );
        ThresholdControl redline = addThresholdControl(
            content, "爆闪触发", preferences.getInt(PREF_REDLINE, DEFAULT_REDLINE)
        );

        addSectionTitle(content, "爆闪设置");
        Switch flashSwitch = createSwitch(
            "红转区爆闪", preferences.getBoolean(PREF_FLASH, true)
        );
        Switch noFlashFifth = createSwitch(
            "5挡不爆闪", preferences.getBoolean(PREF_NO_FLASH_FIFTH, false)
        );
        Switch noFlashSixth = createSwitch(
            "6挡不爆闪", preferences.getBoolean(PREF_NO_FLASH_SIXTH, false)
        );
        LinearLayout flashCard = createCard();
        flashCard.addView(flashSwitch);
        flashCard.addView(noFlashFifth);
        flashCard.addView(noFlashSixth);
        content.addView(flashCard);

        TextView save = createGlassButton("保存转数与效果", true);
        save.setOnClickListener(view -> {
            int outerRpm = outer.getRpm();
            int middleRpm = middle.getRpm();
            int innerRpm = inner.getRpm();
            int redlineRpm = redline.getRpm();
            if (!(outerRpm < middleRpm && middleRpm < innerRpm && innerRpm < redlineRpm)) {
                Toast.makeText(
                    this,
                    "转数阈值必须按绿 → 黄 → 橙 → 爆闪递增",
                    Toast.LENGTH_LONG
                ).show();
                return;
            }
            preferences.edit()
                .putInt(PREF_BAND_1, outerRpm)
                .putInt(PREF_BAND_2, middleRpm)
                .putInt(PREF_BAND_3, innerRpm)
                .putInt(PREF_REDLINE, redlineRpm)
                .putBoolean(PREF_FLASH, flashSwitch.isChecked())
                .putBoolean(PREF_NO_FLASH_FIFTH, noFlashFifth.isChecked())
                .putBoolean(PREF_NO_FLASH_SIXTH, noFlashSixth.isChecked())
                .apply();
            applyDashboardSettings();
            Toast.makeText(this, "转数与爆闪设置已保存", Toast.LENGTH_SHORT).show();
        });
        content.addView(save, cardLayoutParams(12));
        showSubpage(page);
    }

    private void openConnectionPage() {
        LinearLayout page = buildPageShell("连接设置");
        LinearLayout content = (LinearLayout) page.findViewWithTag("content");

        serverInput = new EditText(this);
        serverInput.setSingleLine(true);
        serverInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        serverInput.setText(serverUrl == null ? DEFAULT_SERVER : serverUrl);
        serverInput.setHint("192.168.1.100:8787");
        manualCodeInput = new EditText(this);
        manualCodeInput.setSingleLine(true);
        manualCodeInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        manualCodeInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        manualCodeInput.setHint("六位验证令牌（仅首次手动连接）");
        connectionStatusView = createHelp(lastConnectionState);
        TextView reconnect = createGlassButton("保存地址并重连", true);
        reconnect.setOnClickListener(view -> reconnectFromSettings());
        LinearLayout card = createCard();
        card.addView(serverInput);
        card.addView(manualCodeInput);
        card.addView(connectionStatusView);
        card.addView(reconnect);
        content.addView(card);
        content.addView(createHelp("地址可填写电脑 IPv4、IP:端口或完整 ws:// 地址。可信电脑无需再次输入令牌。"));
        addNavigationRow(content, "可信设备", this::openTrustedDevicesPage);
        showSubpage(page);
    }

    private void openTrustedDevicesPage() {
        showSubpage(buildTrustedDevicesPage());
    }

    private View buildTrustedDevicesPage() {
        LinearLayout page = buildPageShell("可信设备");
        LinearLayout content = (LinearLayout) page.findViewWithTag("content");
        List<TrustedServerRecord> devices = trustedServerStore.all();
        if (devices.isEmpty()) {
            content.addView(createHelp(
                "暂无已验证的电脑。完成一次扫码配对，或在电脑端批准手动配对后，"
                    + "电脑会加入此列表并支持无感连接。"
            ));
            return page;
        }

        content.addView(createHelp("这些电脑已与手机交换独立设备密钥，可自动连接。移除后需要重新验证。"));
        for (TrustedServerRecord device : devices) {
            LinearLayout card = createCard();
            TextView endpoint = createHelp(device.wsUrl);
            EditText name = new EditText(this);
            name.setSingleLine(true);
            name.setText(device.serverName);
            name.setTextColor(TEXT_MAIN);
            name.setHint("设备名称");
            TextView saveName = createGlassButton("保存名称", false);
            TextView remove = createGlassButton("移除此可信设备", false);
            saveName.setOnClickListener(view -> {
                trustedServerStore.rename(device.serverId, name.getText().toString());
                Toast.makeText(this, "可信设备名称已保存", Toast.LENGTH_SHORT).show();
                refreshTrustedDevicesPage();
            });
            remove.setOnClickListener(view -> {
                trustedServerStore.remove(device.serverId);
                Toast.makeText(this, "已移除 " + device.serverName, Toast.LENGTH_SHORT).show();
                refreshTrustedDevicesPage();
            });
            card.addView(name);
            card.addView(endpoint);
            card.addView(saveName, cardLayoutParams(8));
            card.addView(remove, cardLayoutParams(8));
            content.addView(card);
        }
        return page;
    }

    private void refreshTrustedDevicesPage() {
        if (settingsPageStack.isEmpty()) return;
        View oldPage = settingsPageStack.remove(settingsPageStack.size() - 1);
        settingsPanel.removeView(oldPage);
        View page = buildTrustedDevicesPage();
        settingsPageStack.add(page);
        activeSubpage = page;
        page.setElevation(dp(22));
        settingsPanel.addView(page, fullScreenParams());
        resetDepthLayer(page);
    }

    private void openLatencyPage() {
        LinearLayout page = buildPageShell("延迟检查");
        LinearLayout content = (LinearLayout) page.findViewWithTag("content");
        latencyStatusView = createHelp(
            lastLatencyMs < 0 ? "往返延迟：尚未测量" : "当前往返延迟：" + lastLatencyMs + " ms"
        );
        TextView test = createGlassButton("开始 10 次延迟检查", true);
        test.setOnClickListener(view -> beginLatencyCheck());
        LinearLayout card = createCard();
        card.addView(latencyStatusView);
        card.addView(test);
        content.addView(card);
        content.addView(createHelp("结果包含最小值、平均值和最大值，用于判断 Wi-Fi 或热点链路质量。"));
        showSubpage(page);
    }

    private void openExperimentalPage() {
        LinearLayout page = buildPageShell("实验性功能");
        LinearLayout content = (LinearLayout) page.findViewWithTag("content");
        content.addView(createHelp("以下显示只在对应赛段状态满足时出现，默认开启。"));

        Switch stageLength = createSwitch(
            "赛前显示赛段长度",
            preferences.getBoolean(PREF_EXPERIMENT_STAGE_LENGTH, true)
        );
        Switch stageFinish = createSwitch(
            "赛后显示赛段总用时",
            preferences.getBoolean(PREF_EXPERIMENT_STAGE_FINISH, true)
        );
        LinearLayout card = createCard();
        card.addView(stageLength);
        card.addView(stageFinish);
        content.addView(card);

        stageLength.setOnCheckedChangeListener((button, checked) -> {
            preferences.edit().putBoolean(PREF_EXPERIMENT_STAGE_LENGTH, checked).apply();
            applyDashboardSettings();
        });
        stageFinish.setOnCheckedChangeListener((button, checked) -> {
            preferences.edit().putBoolean(PREF_EXPERIMENT_STAGE_FINISH, checked).apply();
            applyDashboardSettings();
        });
        showSubpage(page);
    }

    private void openSimulationPage() {
        LinearLayout page = buildPageShell("模拟数据");
        LinearLayout content = (LinearLayout) page.findViewWithTag("content");
        content.addView(createHelp(
            "免责声明：打滑、腾空和抱死不是 WRCG 原生状态。它们由轮速与各轮胎接地点对地速度推算；"
                + "抱死状态随“显示轮胎打滑状态”开关显示。"
        ));

        Switch wheelSlip = createSwitch(
            "显示轮胎打滑状态",
            preferences.getBoolean(PREF_SIM_WHEEL_SLIP, false)
        );
        Switch wheelAir = createSwitch(
            "显示轮胎腾空状态",
            preferences.getBoolean(PREF_SIM_WHEEL_AIR, false)
        );
        LinearLayout card = createCard();
        card.addView(wheelSlip);
        card.addView(wheelAir);
        content.addView(card);

        wheelSlip.setOnCheckedChangeListener((button, checked) -> {
            preferences.edit().putBoolean(PREF_SIM_WHEEL_SLIP, checked).apply();
            applyDashboardSettings();
        });
        wheelAir.setOnCheckedChangeListener((button, checked) -> {
            preferences.edit().putBoolean(PREF_SIM_WHEEL_AIR, checked).apply();
            applyDashboardSettings();
        });
        showSubpage(page);
    }

    private void openDeveloperPage() {
        LinearLayout page = buildPageShell("开发者功能");
        LinearLayout content = (LinearLayout) page.findViewWithTag("content");
        TextView status = createHelp(
            "版本：1.1.0-beta\n"
                + "协议：WRCG 280-byte / WebSocket\n"
                + "当前状态：" + lastConnectionState + "\n"
                + "电脑地址：" + (serverUrl == null ? "未配置" : serverUrl) + "\n"
                + "最近延迟：" + (lastLatencyMs < 0 ? "未测量" : lastLatencyMs + " ms")
        );
        status.setTag("developerStatus");
        LinearLayout card = createCard();
        card.addView(status);
        content.addView(card);

        TextView reconnect = createGlassButton("重新建立 WebSocket 连接", true);
        reconnect.setOnClickListener(view -> {
            if (serverUrl == null) {
                Toast.makeText(this, "尚未配置电脑地址", Toast.LENGTH_SHORT).show();
                return;
            }
            pendingPairingInvite = null;
            pendingManualCode = "";
            pendingServerUrl = serverUrl;
            connectPending();
            Toast.makeText(this, "正在重新连接", Toast.LENGTH_SHORT).show();
        });
        content.addView(reconnect, cardLayoutParams(10));
        content.addView(createHelp(
            "原始 UDP 包抓取、字段普查和桌面诊断请在电脑端使用开发者工具。"
        ));
        showSubpage(page);
    }

    private void showSubpage(View page) {
        if (settingsTransitioning) return;
        settingsTransitioning = true;
        View previous = activeSubpage == null ? settingsHome : activeSubpage;
        prepareDepthLayer(previous);
        activeSubpage = page;
        settingsPageStack.add(page);
        int slideDistance = Math.max(settingsPanel.getWidth(), root.getWidth());
        page.setTranslationX(slideDistance > 0 ? slideDistance : dp(600));
        page.setScaleX(1f);
        page.setScaleY(1f);
        page.setElevation(dp(22));
        settingsPanel.addView(page, fullScreenParams());
        previous.animate()
            .scaleX(PAGE_DEPTH_SCALE)
            .scaleY(PAGE_DEPTH_SCALE)
            .setDuration(PAGE_ENTER_DURATION)
            .setInterpolator(new DecelerateInterpolator())
            .start();
        page.animate()
            .translationX(0f)
            .setDuration(PAGE_ENTER_DURATION)
            .setInterpolator(new DecelerateInterpolator())
            .withEndAction(() -> settingsTransitioning = false)
            .start();
        applyImmersive(false);
    }

    private void closeSubpage() {
        if (settingsPageStack.isEmpty()) return;
        settingsTransitioning = true;
        View page = settingsPageStack.remove(settingsPageStack.size() - 1);
        View previous = settingsPageStack.isEmpty()
            ? settingsHome
            : settingsPageStack.get(settingsPageStack.size() - 1);
        activeSubpage = settingsPageStack.isEmpty()
            ? null
            : settingsPageStack.get(settingsPageStack.size() - 1);
        page.animate().cancel();
        previous.animate().cancel();
        prepareDepthLayer(previous);
        previous.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(PAGE_EXIT_DURATION)
            .setInterpolator(new DecelerateInterpolator())
            .start();
        page.animate()
            .translationX(Math.max(settingsPanel.getWidth(), root.getWidth()))
            .setDuration(PAGE_EXIT_DURATION)
            .setInterpolator(new AccelerateInterpolator())
            .withEndAction(() -> {
                settingsPanel.removeView(page);
                resetDepthLayer(previous);
                settingsTransitioning = false;
            })
            .start();
    }

    private void openSettings() {
        if (settingsVisible || themeSelectionVisible || dashboardVisible || previewingTheme) return;
        settingsTransitioning = false;
        settingsVisible = true;
        for (View page : settingsPageStack) {
            settingsPanel.removeView(page);
        }
        settingsPageStack.clear();
        activeSubpage = null;
        serverInput = null;
        manualCodeInput = null;
        connectionStatusView = null;
        latencyStatusView = null;
        prepareDepthLayer(homeView);
        settingsHome.setVisibility(View.VISIBLE);
        resetDepthLayer(settingsHome);
        settingsPanel.bringToFront();
        settingsPanel.animate().cancel();
        settingsPanel.setVisibility(View.VISIBLE);
        settingsPanel.setTranslationX(Math.max(root.getWidth(), dp(500)));
        homeView.animate()
            .scaleX(PAGE_DEPTH_SCALE)
            .scaleY(PAGE_DEPTH_SCALE)
            .setDuration(PAGE_ENTER_DURATION)
            .setInterpolator(new DecelerateInterpolator())
            .start();
        settingsPanel.animate()
            .translationX(0f)
            .setDuration(PAGE_ENTER_DURATION)
            .setInterpolator(new DecelerateInterpolator())
            .start();
        registerSettingsBack();
        registerDefaultBack();
        applyImmersive(false);
    }

    private void closeSettings() {
        if (!settingsVisible) return;
        settingsTransitioning = false;
        unregisterSettingsBack();
        settingsVisible = false;
        if (activeSubpage != null) activeSubpage.animate().cancel();
        settingsPanel.animate().cancel();
        prepareDepthLayer(homeView);
        homeView.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(PAGE_EXIT_DURATION)
            .setInterpolator(new DecelerateInterpolator())
            .start();
        settingsPanel.animate()
            .translationX(Math.max(root.getWidth(), dp(500)))
            .setDuration(PAGE_EXIT_DURATION)
            .setInterpolator(new AccelerateInterpolator())
            .withEndAction(() -> {
                settingsPanel.setVisibility(View.GONE);
                for (View page : settingsPageStack) settingsPanel.removeView(page);
                settingsPageStack.clear();
                activeSubpage = null;
                resetDepthLayer(settingsHome);
                resetDepthLayer(homeView);
                unregisterDefaultBack();
            })
            .start();
        applyImmersive(false);
    }

    private void prepareDepthLayer(View page) {
        if (page == null) return;
        page.animate().cancel();
        page.setPivotX(page.getWidth() * 0.5f);
        page.setPivotY(page.getHeight() * 0.5f);
    }

    private void resetDepthLayer(View page) {
        if (page == null) return;
        page.animate().cancel();
        page.setScaleX(1f);
        page.setScaleY(1f);
        page.setAlpha(1f);
        page.setTranslationX(0f);
        page.setTranslationY(0f);
    }

    private static float interpolate(float start, float end, float progress) {
        return start + (end - start) * progress;
    }

    private void registerDefaultBack() {
        if (android.os.Build.VERSION.SDK_INT < 33 || defaultBackCallback != null) return;
        defaultBackCallback = this::handleBack;
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            defaultBackCallback
        );
    }

    private void unregisterDefaultBack() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && defaultBackCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(defaultBackCallback);
            defaultBackCallback = null;
        }
    }

    private void handleBack() {
        if (previewingTheme) {
            exitThemePreview();
            return;
        }
        if (themeSelectionVisible) {
            closeThemeSelection();
            return;
        }
        if (settingsVisible) {
            navigateBack();
            return;
        }
        if (dashboardVisible) {
            exitDashboard();
            return;
        }
        finish();
    }

    private void registerThemeBack() {
        if (android.os.Build.VERSION.SDK_INT < 33 || themeBackCallback != null) return;
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            themeBackCallback = new OnBackAnimationCallback() {
                @Override
                public void onBackStarted(BackEvent backEvent) {
                    themePanel.animate().cancel();
                    homeView.animate().cancel();
                }

                @Override
                public void onBackProgressed(BackEvent backEvent) {
                    float progress = Math.max(0f, Math.min(1f, backEvent.getProgress()));
                    themePanel.setTranslationX(themePanel.getWidth() * progress);
                    homeView.setScaleX(interpolate(PAGE_DEPTH_SCALE, 1f, progress));
                    homeView.setScaleY(interpolate(PAGE_DEPTH_SCALE, 1f, progress));
                }

                @Override
                public void onBackCancelled() {
                    themePanel.animate()
                        .translationX(0f)
                        .setDuration(180L)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
                    homeView.animate()
                        .scaleX(PAGE_DEPTH_SCALE)
                        .scaleY(PAGE_DEPTH_SCALE)
                        .setDuration(180L)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
                }

                @Override
                public void onBackInvoked() {
                    closeThemeSelection();
                }
            };
        } else {
            themeBackCallback = () -> closeThemeSelection();
        }
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_OVERLAY,
            themeBackCallback
        );
    }

    private void unregisterThemeBack() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && themeBackCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(themeBackCallback);
            themeBackCallback = null;
        }
    }

    private void registerSettingsBack() {
        if (android.os.Build.VERSION.SDK_INT < 33 || settingsBackCallback != null) return;
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            settingsBackCallback = new OnBackAnimationCallback() {
                @Override
                public void onBackStarted(BackEvent backEvent) {
                    settingsTransitioning = false;
                    if (activeSubpage != null) {
                        activeSubpage.animate().cancel();
                        View previous = settingsPageStack.size() >= 2
                            ? settingsPageStack.get(settingsPageStack.size() - 2)
                            : settingsHome;
                        previous.animate().cancel();
                    } else {
                        settingsPanel.animate().cancel();
                        homeView.animate().cancel();
                    }
                }

                @Override
                public void onBackProgressed(BackEvent backEvent) {
                    float progress = Math.max(0f, Math.min(1f, backEvent.getProgress()));
                    if (activeSubpage != null) {
                        activeSubpage.setTranslationX(settingsPanel.getWidth() * progress);
                        View previous = settingsPageStack.size() >= 2
                            ? settingsPageStack.get(settingsPageStack.size() - 2)
                            : settingsHome;
                        previous.setScaleX(interpolate(PAGE_DEPTH_SCALE, 1f, progress));
                        previous.setScaleY(interpolate(PAGE_DEPTH_SCALE, 1f, progress));
                    } else {
                        settingsPanel.setTranslationX(settingsPanel.getWidth() * progress);
                        homeView.setScaleX(interpolate(PAGE_DEPTH_SCALE, 1f, progress));
                        homeView.setScaleY(interpolate(PAGE_DEPTH_SCALE, 1f, progress));
                    }
                }

                @Override
                public void onBackCancelled() {
                    if (activeSubpage != null) {
                        View previous = settingsPageStack.size() >= 2
                            ? settingsPageStack.get(settingsPageStack.size() - 2)
                            : settingsHome;
                        activeSubpage.animate()
                            .translationX(0f)
                            .setDuration(180L)
                            .setInterpolator(new DecelerateInterpolator())
                            .start();
                        previous.animate()
                            .scaleX(PAGE_DEPTH_SCALE)
                            .scaleY(PAGE_DEPTH_SCALE)
                            .setDuration(180L)
                            .setInterpolator(new DecelerateInterpolator())
                            .start();
                    } else {
                        settingsPanel.animate()
                            .translationX(0f)
                            .setDuration(180L)
                            .setInterpolator(new DecelerateInterpolator())
                            .start();
                        homeView.animate()
                            .scaleX(PAGE_DEPTH_SCALE)
                            .scaleY(PAGE_DEPTH_SCALE)
                            .setDuration(180L)
                            .setInterpolator(new DecelerateInterpolator())
                            .start();
                    }
                }

                @Override
                public void onBackInvoked() {
                    navigateBack();
                }
            };
        } else {
            settingsBackCallback = this::navigateBack;
        }
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_OVERLAY,
            settingsBackCallback
        );
    }

    private void navigateBack() {
        if (activeSubpage != null) closeSubpage();
        else closeSettings();
    }

    private void unregisterSettingsBack() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && settingsBackCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(settingsBackCallback);
            settingsBackCallback = null;
        }
    }

    @Override
    @SuppressLint("GestureBackNavigation")
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        handleBack();
    }

    private void reconnectFromSettings() {
        if (serverInput == null) return;
        String normalized = normalizeServerUrl(serverInput.getText().toString());
        if (normalized == null) {
            Toast.makeText(this, "地址格式无效", Toast.LENGTH_SHORT).show();
            return;
        }
        TrustedServerRecord trusted = trustedServerStore.findByUrl(normalized);
        String token = manualCodeInput == null
            ? ""
            : manualCodeInput.getText().toString().trim();
        if (trusted == null && !token.matches("\\d{6}")) {
            Toast.makeText(this, "首次手动连接请输入六位验证令牌", Toast.LENGTH_LONG).show();
            shake(manualCodeInput);
            return;
        }
        serverUrl = normalized;
        preferences.edit().putString(PREF_SERVER, normalized).apply();
        serverInput.setText(normalized);
        if (homeAddressInput != null) homeAddressInput.setText(normalized);
        pendingPairingInvite = null;
        pendingManualCode = trusted == null ? token : "";
        pendingServerUrl = normalized;
        connectPending();
        if (manualCodeInput != null) manualCodeInput.setText("");
        Toast.makeText(this, "正在连接 " + hostLabel(normalized), Toast.LENGTH_SHORT).show();
    }

    private void beginLatencyCheck() {
        if (client == null) {
            Toast.makeText(this, "尚未建立连接", Toast.LENGTH_SHORT).show();
            return;
        }
        latencyCheckActive = true;
        latencySamples.clear();
        if (latencyStatusView != null) latencyStatusView.setText("正在采样 0 / 10");
        uiHandler.removeCallbacks(latencyHeartbeat);
        for (int index = 0; index < 10; index += 1) {
            final int sample = index;
            uiHandler.postDelayed(() -> {
                if (latencyCheckActive) {
                    if (latencyStatusView != null) {
                        latencyStatusView.setText("正在采样 " + sample + " / 10");
                    }
                    if (client != null) client.ping();
                }
            }, index * 110L);
        }
        uiHandler.postDelayed(this::finishLatencyCheck, 1600L);
    }

    private void finishLatencyCheck() {
        latencyCheckActive = false;
        if (latencySamples.isEmpty()) {
            if (latencyStatusView != null) latencyStatusView.setText("测速失败：没有收到服务器响应");
        } else {
            long min = Long.MAX_VALUE;
            long max = 0L;
            long total = 0L;
            for (long sample : latencySamples) {
                min = Math.min(min, sample);
                max = Math.max(max, sample);
                total += sample;
            }
            lastLatencyMs = total / latencySamples.size();
            if (latencyStatusView != null) {
                latencyStatusView.setText(
                    "往返延迟：最小 " + min + " ms · 平均 " + lastLatencyMs
                        + " ms · 最大 " + max + " ms（" + latencySamples.size() + " 次）"
                );
            }
        }
        if (client != null) {
            uiHandler.removeCallbacks(latencyHeartbeat);
            uiHandler.postDelayed(latencyHeartbeat, 3000L);
        }
    }

    private void connectPending() {
        String url = pendingServerUrl == null ? serverUrl : pendingServerUrl;
        if (url == null) return;
        if (client != null) client.shutdown();
        dashboard.setEndpoint(hostLabel(url));
        TrustedServerRecord trusted = pendingPairingInvite == null
            ? trustedServerStore.findByUrl(url)
            : null;
        client = new TelemetryClient(
            this,
            url,
            trusted,
            pendingPairingInvite,
            pendingManualCode,
            this
        );
        client.start();
    }

    private void applyDashboardSettings() {
        applyDashboardSettings(preferences.getInt(PREF_THEME, 0));
    }

    private void applyDashboardSettings(int themeIndex) {
        dashboard.configure(
            new int[]{
                preferences.getInt(PREF_BAND_1, DEFAULT_BAND_1),
                preferences.getInt(PREF_BAND_2, DEFAULT_BAND_2),
                preferences.getInt(PREF_BAND_3, DEFAULT_BAND_3)
            },
            preferences.getInt(PREF_REDLINE, DEFAULT_REDLINE),
            preferences.getBoolean(PREF_FLASH, true),
            preferences.getBoolean(PREF_NO_FLASH_FIFTH, false),
            preferences.getBoolean(PREF_NO_FLASH_SIXTH, false),
            preferences.getBoolean(PREF_EXPERIMENT_STAGE_LENGTH, true),
            preferences.getBoolean(PREF_EXPERIMENT_STAGE_FINISH, true),
            preferences.getBoolean(PREF_SIM_WHEEL_SLIP, false),
            preferences.getBoolean(PREF_SIM_WHEEL_AIR, false),
            themeIndex
        );
    }

    private void addSectionTitle(LinearLayout parent, String value) {
        TextView title = new TextView(this);
        title.setText(value);
        title.setTextSize(17);
        title.setTextColor(ORANGE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, dp(18), 0, dp(8));
        parent.addView(title);
    }

    private TextView createHelp(String text) {
        TextView help = new TextView(this);
        help.setText(text);
        help.setTextSize(12);
        help.setTextColor(TEXT_MUTED);
        help.setLineSpacing(0, 1.22f);
        return help;
    }

    private Switch createSwitch(String text, boolean checked) {
        Switch toggle = new Switch(this);
        toggle.setText(text);
        toggle.setTextSize(14);
        toggle.setChecked(checked);
        toggle.setPadding(0, dp(7), 0, dp(7));
        return toggle;
    }

    private LinearLayout createCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(new GlassDrawable(dp(16), GLASS_NEUTRAL, dp(1f), 42));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        params.topMargin = dp(7);
        params.bottomMargin = dp(7);
        card.setLayoutParams(params);
        return card;
    }

    private LinearLayout.LayoutParams cardLayoutParams(int topMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        params.topMargin = dp(topMarginDp);
        return params;
    }

    private void addCard(LinearLayout parent, View... children) {
        LinearLayout card = createCard();
        for (View child : children) {
            if (child.getParent() != null) ((ViewGroup) child.getParent()).removeView(child);
            card.addView(child, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ));
        }
        parent.addView(card);
    }

    private Button createTextButton(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(13);
        return button;
    }

    private ThresholdControl addThresholdControl(LinearLayout parent, String title, int value) {
        TextView label = new TextView(this);
        label.setTextSize(14);
        label.setTextColor(Color.WHITE);
        SeekBar seekBar = new SeekBar(this);
        seekBar.setMax(110);
        int clamped = Math.max(1000, Math.min(12000, value));
        seekBar.setProgress(Math.round((clamped - 1000) / 100f));
        ThresholdControl control = new ThresholdControl(seekBar, label, title);
        control.refresh();
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                control.refresh();
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });
        addCard(parent, label, seekBar);
        return control;
    }

    private static String normalizeServerUrl(String raw) {
        if (raw == null) return null;
        String value = raw.trim();
        if (value.isEmpty()) return null;
        if (value.startsWith("http://")) value = "ws://" + value.substring(7);
        if (value.startsWith("https://")) value = "wss://" + value.substring(8);
        if (!value.startsWith("ws://") && !value.startsWith("wss://")) value = "ws://" + value;
        try {
            URI input = new URI(value);
            String scheme = input.getScheme();
            String host = input.getHost();
            if (scheme == null || host == null) return null;
            int port = input.getPort() > 0 ? input.getPort() : 8787;
            String path = input.getRawPath();
            if (path == null || path.isEmpty() || "/".equals(path)) path = "/ws";
            return new URI(scheme, null, host, port, path, null, null).toString();
        } catch (URISyntaxException error) {
            return null;
        }
    }

    private static String hostLabel(String url) {
        try {
            URI uri = URI.create(url);
            return uri.getHost() + ":" + (uri.getPort() > 0 ? uri.getPort() : 8787);
        } catch (RuntimeException ignored) {
            return url;
        }
    }

    private void applyImmersive(boolean immersive) {
        immersiveLayout = immersive;
        if (appliedImmersiveMode != null && appliedImmersiveMode == immersive) return;
        appliedImmersiveMode = immersive;
        View decorView = getWindow().getDecorView();
        if (decorView == null) return;
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams attributes = getWindow().getAttributes();
            attributes.layoutInDisplayCutoutMode = immersive
                ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER;
            getWindow().setAttributes(attributes);
        }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().setStatusBarColor(immersive ? Color.TRANSPARENT : BACKGROUND);
            getWindow().setNavigationBarColor(immersive ? Color.TRANSPARENT : BACKGROUND);
            WindowInsetsController controller = decorView.getWindowInsetsController();
            if (controller != null) {
                if (immersive) {
                    controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                    controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    );
                } else {
                    controller.show(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                }
                controller.setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
            }
        } else {
            getWindow().setStatusBarColor(immersive ? Color.TRANSPARENT : BACKGROUND);
            getWindow().setNavigationBarColor(immersive ? Color.TRANSPARENT : BACKGROUND);
            if (immersive) {
                decorView.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                );
            } else {
                decorView.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            }
        }
        if (root != null) root.requestApplyInsets();
    }

    @Override
    public void onConnectionState(int state, String detail) {
        runOnUiThread(() -> {
            String stateLabel = state == TelemetryClient.STATE_CONNECTED ? "LIVE"
                : state == TelemetryClient.STATE_CONNECTING ? "CONNECT" : "OFFLINE";
            lastConnectionState = stateLabel + " · " + detail;
            dashboard.setConnectionState(stateLabel, detail);
            if (connectionStatusView != null) {
                connectionStatusView.setText(lastConnectionState + "\n"
                    + (serverUrl == null ? "" : serverUrl));
            }
            if (state == TelemetryClient.STATE_CONNECTED) {
                updateHomeStatus("已连接 · " + (serverUrl == null ? "" : hostLabel(serverUrl)),
                    "点击「进入仪表盘」进入横屏仪表");
                uiHandler.removeCallbacks(latencyHeartbeat);
                uiHandler.postDelayed(latencyHeartbeat, 1200L);
            } else if (state == TelemetryClient.STATE_CONNECTING) {
                updateHomeStatus("正在连接…", detail);
                uiHandler.removeCallbacks(latencyHeartbeat);
            } else {
                updateHomeStatus("未连接", detail + "\n确认电脑端服务已启动，且手机与电脑同一 Wi-Fi");
                uiHandler.removeCallbacks(latencyHeartbeat);
            }
        });
    }

    @Override
    public void onTelemetry(TelemetryFrame telemetry) {
        runOnUiThread(() -> dashboard.setTelemetry(telemetry));
    }

    @Override
    public void onPaired(TrustedServerRecord trustedServer) {
        runOnUiThread(() -> {
            trustedServerStore.save(trustedServer);
            serverUrl = trustedServer.wsUrl;
            preferences.edit().putString(PREF_SERVER, serverUrl).apply();
            pendingPairingInvite = null;
            pendingManualCode = "";
            updateHomeStatus(
                "可信设备已配对",
                trustedServer.serverName + " 可在下次启动时无感连接"
            );
        });
    }

    @Override
    public void onLatency(long roundTripMs) {
        runOnUiThread(() -> {
            lastLatencyMs = roundTripMs;
            if (latencyCheckActive) {
                latencySamples.add(roundTripMs);
            } else if (latencyStatusView != null) {
                latencyStatusView.setText("当前往返延迟：" + lastLatencyMs + " ms");
            }
        });
    }

    private FrameLayout.LayoutParams fullScreenParams() {
        return new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        );
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private final class ThresholdControl {
        private final SeekBar seekBar;
        private final TextView label;
        private final String title;

        private ThresholdControl(SeekBar seekBar, TextView label, String title) {
            this.seekBar = seekBar;
            this.label = label;
            this.title = title;
        }

        private int getRpm() {
            return 1000 + seekBar.getProgress() * 100;
        }

        private void refresh() {
            label.setText(title + "：" + getRpm() + " RPM");
        }
    }
}
