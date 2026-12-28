package com.my.newproject;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

public class GuardOverlayManager {

    private static final String SUPPORT_WHATSAPP_URL = "https://wa.me/201202763155";
    private static final String PREFS_NAME = "killer_control";
    private static final String KEY_VIDEO_ROTATION_COUNT = "floating_video_rotation_count";

    private static final String VIDEO_PRIMARY = "quran_video";
    private static final String VIDEO_SECONDARY = "ggdd";
    private static final int ROTATION_BLOCK_SIZE = 1;

    // معرّفات ثابتة لتوزيع شاشة التحذير بدقة على جميع المقاسات
    private static final int ID_CODE_BADGE = 10101;
    private static final int ID_VIDEO_BLOCK = 10102;
    private static final int ID_DEV_FOOTER = 10103;

    private final AccessibilityService service;
    private final WindowManager windowManager;
    private final Handler mainHandler;

    private final Typeface fontBold;
    private final Typeface fontReg;
    private final Typeface kelmaFont;

    private View visualBlurOverlay = null;
    private View tamperProtectionOverlay = null;
    private View chevronCascadeOverlay = null;

    private View deviceLockOverlay = null;
    private TextView deviceLockTimerTv = null;
    private TextView deviceLockMsgTv = null;
    private Runnable lockCountdownTask = null;

    private View appBlockedOverlay = null;
    private TextView appBlockedTimerTv = null;
    private Runnable appBlockedCountdownTask = null;

    private Runnable emergencyRecheckTask = null;

    private Bitmap currentBlurBitmap = null;
    private volatile boolean isFloatingWarningActive = false;

    private long lastSoundTime = 0;

    public GuardOverlayManager(AccessibilityService service, WindowManager windowManager, Handler mainHandler) {
        this.service = service;
        this.windowManager = windowManager;
        this.mainHandler = mainHandler;

        this.fontBold = loadFont("tajawal_bold.ttf", Typeface.DEFAULT_BOLD);
        this.fontReg = loadFont("tajawal_regular.ttf", Typeface.DEFAULT);
        this.kelmaFont = loadFont("kelma_font.ttf", this.fontBold);
    }

    private Typeface loadFont(String fileName, Typeface fallback) {
        String[] candidates = {fileName, "fonts/" + fileName};
        for (String path : candidates) {
            try {
                return Typeface.createFromAsset(service.getAssets(), path);
            } catch (Exception ignored) {
            }
        }
        return fallback;
    }

    private int dp(int value) {
        float density = service.getResources().getDisplayMetrics().density;
        return Math.round(value * density);
    }

    public boolean isTamperOverlayShowing() {
        return tamperProtectionOverlay != null;
    }

    public boolean isDeviceLockShowing() {
        return deviceLockOverlay != null;
    }

    public boolean isFloatingWarningActive() {
        return isFloatingWarningActive;
    }

    public boolean isVideoReminderShowing() {
        return false;
    }

    public boolean triggerSearchReminderIfDue(final boolean debugMode, final Runnable onBackgroundCleanup) {
        return false;
    }

    public void hideVideoReminderOverlayImmediate() {
    }

    // ============================================================
    // [تعديل] تصفير علم نافذة الحظر عند إغلاقها (لمنع وميض فيسبوك)
    // ============================================================
    private void resetBlockDialogFlag() {
        try {
            if (service instanceof MyAccessibilityService) {
                ((MyAccessibilityService) service).resetBlockDialogFlag();
            }
        } catch (Exception ignored) {
        }
    }

    private String getNextAlternatingVideoName() {
        SharedPreferences prefs = service.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        int count = prefs.getInt(KEY_VIDEO_ROTATION_COUNT, 0);
        boolean useSecondary = ((count / ROTATION_BLOCK_SIZE) % 2) == 1;
        prefs.edit().putInt(KEY_VIDEO_ROTATION_COUNT, count + 1).commit();
        return useSecondary ? VIDEO_SECONDARY : VIDEO_PRIMARY;
    }

    // ============================================================
    // 0. أنيميشن الـ 5 شيفرونات الهابطة (بعرض الشاشة + تعبئة كاملة + تزامن مع Home)
    // ============================================================

    public void showChevronCascadeAndGoHome(final String toastMessage, final Runnable onDone) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (windowManager == null) return;
                hideChevronCascadeOverlay();

                try {
                    final ChevronCascadeView cascadeView = new ChevronCascadeView(service);

                    int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                            ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE;

                    WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                            WindowManager.LayoutParams.MATCH_PARENT,
                            WindowManager.LayoutParams.MATCH_PARENT,
                            layoutFlag,
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                                    | WindowManager.LayoutParams.FLAG_FULLSCREEN,
                            PixelFormat.TRANSLUCENT
                    );
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        params.layoutInDisplayCutoutMode =
                                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                    }

                    windowManager.addView(cascadeView, params);
                    chevronCascadeOverlay = cascadeView;

                    cascadeView.startCascade(
                            140L,
                            new Runnable() {
                                @Override
                                public void run() {
                                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
                                }
                            },
                            new Runnable() {
                                @Override
                                public void run() {
                                    if (toastMessage != null && !toastMessage.trim().isEmpty()) {
                                        Toast.makeText(service.getApplicationContext(), toastMessage, Toast.LENGTH_LONG).show();
                                    }
                                    mainHandler.postDelayed(new Runnable() {
                                        @Override
                                        public void run() {
                                            cascadeView.animate()
                                                    .alpha(0f)
                                                    .setDuration(80L)
                                                    .withEndAction(new Runnable() {
                                                        @Override
                                                        public void run() {
                                                            hideChevronCascadeOverlay();
                                                            if (onDone != null) onDone.run();
                                                        }
                                                    })
                                                    .start();
                                        }
                                    }, 350L);
                                }
                            }
                    );
                } catch (Exception e) {
                    hideChevronCascadeOverlay();
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
                    if (onDone != null) onDone.run();
                }
            }
        });
    }

    public void hideChevronCascadeOverlay() {
        try {
            if (chevronCascadeOverlay != null && windowManager != null) {
                if (chevronCascadeOverlay.getParent() != null) {
                    windowManager.removeView(chevronCascadeOverlay);
                }
                chevronCascadeOverlay = null;
            }
        } catch (Exception ignored) {
        }
    }

    private static class ChevronCascadeView extends View {
        private static final int TOTAL_CHEVRONS = 5;
        private static final int CHEVRON_FILL_COLOR = Color.argb(95, 255, 255, 255);

        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path chevronPath = new Path();
        private final Handler animHandler = new Handler(Looper.getMainLooper());
        private int visibleCount = 0;

        ChevronCascadeView(Context context) {
            super(context);
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(CHEVRON_FILL_COLOR);

            edgePaint.setStyle(Paint.Style.STROKE);
            edgePaint.setColor(Color.parseColor("#44000000"));
            edgePaint.setStrokeWidth(dpF(1.5f));
            edgePaint.setStrokeJoin(Paint.Join.ROUND);
        }

        void startCascade(final long stepDelayMs, final Runnable onGoHomeTrigger, final Runnable onFinished) {
            visibleCount = 0;
            invalidate();
            for (int i = 1; i <= TOTAL_CHEVRONS; i++) {
                final int count = i;
                animHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        visibleCount = count;
                        invalidate();
                        if (count == 2 && onGoHomeTrigger != null) {
                            onGoHomeTrigger.run();
                        }
                        if (count == TOTAL_CHEVRONS && onFinished != null) {
                            onFinished.run();
                        }
                    }
                }, i * stepDelayMs);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (visibleCount <= 0) return;

            float w = getWidth();
            float h = getHeight();

            float itemW = w * 0.88f;
            float itemH = dpF(56f);
            float tipDepth = dpF(38f);
            float topStart = h * 0.10f;
            float bottomEnd = h * 0.82f;
            float usableH = bottomEnd - topStart;
            float stepY = (usableH - (itemH + tipDepth)) / (TOTAL_CHEVRONS - 1);

            float startX = (w - itemW) / 2f;
            float midX = w / 2f;

            for (int i = 0; i < visibleCount; i++) {
                float top = topStart + (i * stepY);

                int alpha = (i == visibleCount - 1) ? 245 : Math.max(95, 245 - ((visibleCount - 1 - i) * 35));
                fillPaint.setAlpha(alpha);
                edgePaint.setAlpha(Math.min(90, alpha / 3));

                chevronPath.reset();
                chevronPath.moveTo(startX, top);
                chevronPath.lineTo(midX, top + tipDepth);
                chevronPath.lineTo(startX + itemW, top);
                chevronPath.lineTo(startX + itemW, top + itemH);
                chevronPath.lineTo(midX, top + itemH + tipDepth);
                chevronPath.lineTo(startX, top + itemH);
                chevronPath.close();

                canvas.drawPath(chevronPath, fillPaint);
                canvas.drawPath(chevronPath, edgePaint);
            }
        }

        private float dpF(float v) {
            return v * getResources().getDisplayMetrics().density;
        }
    }

    // ============================================================
    // 1. شاشة قفل الهاتف بالكامل
    // ============================================================

    public void showDeviceLockOverlay(final String customMessage, final boolean isDailyLimit) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (windowManager == null) return;

                String displayMsg = (customMessage != null && !customMessage.trim().isEmpty())
                        ? customMessage.trim()
                        : (isDailyLimit
                        ? "انتهى وقت الاستخدام المسموح للهاتف في هذه الدورة. سيعود للعمل تلقائياً عند انتهاء العداد أو بأمر المشرف."
                        : "تم إيقاف الهاتف مؤقتاً من لوحة تحكم المشرف.");

                if (deviceLockOverlay != null) {
                    if (deviceLockMsgTv != null) deviceLockMsgTv.setText(displayMsg);
                    return;
                }

                try {
                    RelativeLayout root = new RelativeLayout(service);
                    root.setBackgroundColor(Color.BLACK);
                    root.setClickable(true);
                    root.setFocusable(true);

                    root.setSystemUiVisibility(
                            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    );

                    LinearLayout box = new LinearLayout(service);
                    box.setOrientation(LinearLayout.VERTICAL);
                    box.setGravity(Gravity.CENTER_HORIZONTAL);
                    box.setPadding(dp(24), 0, dp(24), 0);

                    TextView titleTv = new TextView(service);
                    titleTv.setText(isDailyLimit ? "انتهى وقت الاستخدام" : "الهاتف مقفول مؤقتاً");
                    titleTv.setTextColor(Color.WHITE);
                    titleTv.setTextSize(26);
                    titleTv.setTypeface(fontBold);
                    titleTv.setGravity(Gravity.CENTER);
                    titleTv.setPadding(0, 0, 0, dp(12));

                    deviceLockMsgTv = new TextView(service);
                    deviceLockMsgTv.setText(displayMsg);
                    deviceLockMsgTv.setTextColor(Color.parseColor("#9CA3AF"));
                    deviceLockMsgTv.setTextSize(14);
                    deviceLockMsgTv.setTypeface(fontReg);
                    deviceLockMsgTv.setGravity(Gravity.CENTER);
                    deviceLockMsgTv.setLineSpacing(dp(5), 1.0f);
                    deviceLockMsgTv.setPadding(dp(8), 0, dp(8), dp(28));

                    LinearLayout timerCard = new LinearLayout(service);
                    timerCard.setOrientation(LinearLayout.VERTICAL);
                    timerCard.setGravity(Gravity.CENTER);
                    timerCard.setPadding(dp(20), dp(22), dp(20), dp(22));

                    GradientDrawable cardBg = new GradientDrawable();
                    cardBg.setColor(Color.parseColor("#0A0A0A"));
                    cardBg.setStroke(dp(1), Color.parseColor("#2A2A2A"));
                    cardBg.setCornerRadius(dp(18));
                    timerCard.setBackground(cardBg);

                    TextView timerLabelTv = new TextView(service);
                    timerLabelTv.setText("سيتم فتح الهاتف بعد");
                    timerLabelTv.setTextColor(Color.parseColor("#9CA3AF"));
                    timerLabelTv.setTextSize(13);
                    timerLabelTv.setTypeface(fontBold);
                    timerLabelTv.setGravity(Gravity.CENTER);
                    timerLabelTv.setPadding(0, 0, 0, dp(10));

                    deviceLockTimerTv = new TextView(service);
                    deviceLockTimerTv.setTextColor(Color.WHITE);
                    deviceLockTimerTv.setTextSize(38);
                    deviceLockTimerTv.setTypeface(fontBold);
                    deviceLockTimerTv.setGravity(Gravity.CENTER);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        deviceLockTimerTv.setLetterSpacing(0.08f);
                    }

                    timerCard.addView(timerLabelTv);
                    timerCard.addView(deviceLockTimerTv);

                    box.addView(titleTv);
                    box.addView(deviceLockMsgTv);
                    box.addView(timerCard, new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                    ));

                    RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(
                            RelativeLayout.LayoutParams.MATCH_PARENT,
                            RelativeLayout.LayoutParams.WRAP_CONTENT
                    );
                    lp.addRule(RelativeLayout.CENTER_IN_PARENT);
                    root.addView(box, lp);

                    int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                            ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE;

                    int flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR
                            | WindowManager.LayoutParams.FLAG_FULLSCREEN;

                    WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                            WindowManager.LayoutParams.MATCH_PARENT,
                            WindowManager.LayoutParams.MATCH_PARENT,
                            layoutFlag,
                            flags,
                            PixelFormat.TRANSLUCENT
                    );
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        params.layoutInDisplayCutoutMode =
                                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        params.layoutInDisplayCutoutMode =
                                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                    }

                    windowManager.addView(root, params);
                    deviceLockOverlay = root;

                    startLockCountdownUpdater(isDailyLimit);
                } catch (Exception ignored) {
                }
            }
        });
    }

    private void startLockCountdownUpdater(final boolean isDailyLimit) {
        if (lockCountdownTask != null) {
            mainHandler.removeCallbacks(lockCountdownTask);
        }
        lockCountdownTask = new Runnable() {
            @Override
            public void run() {
                if (deviceLockOverlay == null || deviceLockTimerTv == null) return;

                long remMs;
                if (isDailyLimit) {
                    remMs = SheikhPolicyManager.getRemainingGlobalCycleMs(service);
                    if (remMs <= 0L && !SheikhPolicyManager.isGlobalDailyLimitExceeded(service)) {
                        hideDeviceLockOverlay();
                        return;
                    }
                } else {
                    remMs = SheikhPolicyManager.getRemainingLockMs(service);
                    if (remMs <= 0L) {
                        hideDeviceLockOverlay();
                        return;
                    }
                }

                long totalSec = Math.max(0L, remMs) / 1000L;
                long hrs = totalSec / 3600L;
                long mins = (totalSec % 3600L) / 60L;
                long secs = totalSec % 60L;
                deviceLockTimerTv.setText(String.format(Locale.US, "%02d : %02d : %02d", hrs, mins, secs));

                mainHandler.postDelayed(this, 1000);
            }
        };
        mainHandler.post(lockCountdownTask);
    }

    public void hideDeviceLockOverlay() {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (lockCountdownTask != null) {
                    mainHandler.removeCallbacks(lockCountdownTask);
                    lockCountdownTask = null;
                }
                try {
                    if (deviceLockOverlay != null && windowManager != null) {
                        if (deviceLockOverlay.getParent() != null) {
                            windowManager.removeView(deviceLockOverlay);
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    deviceLockOverlay = null;
                    deviceLockTimerTv = null;
                    deviceLockMsgTv = null;
                }
            }
        });
    }

    // ============================================================
    // 2. شاشة حظر تطبيق معين
    // ============================================================

    public void showAppBlockedOverlay(final String customMessage, final boolean isPermanentBlock) {
        showAppBlockedOverlay(customMessage, isPermanentBlock, null);
    }

    public void showAppBlockedOverlay(final String customMessage, final boolean isPermanentBlock, final String blockedPkg) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (windowManager == null || appBlockedOverlay != null) return;
                try {
                    RelativeLayout root = new RelativeLayout(service);
                    root.setBackgroundColor(Color.BLACK);
                    root.setClickable(true);
                    root.setFocusable(true);

                    root.setSystemUiVisibility(
                            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    );

                    LinearLayout box = new LinearLayout(service);
                    box.setOrientation(LinearLayout.VERTICAL);
                    box.setGravity(Gravity.CENTER_HORIZONTAL);
                    box.setPadding(dp(24), 0, dp(24), 0);

                    TextView titleTv = new TextView(service);
                    titleTv.setText(isPermanentBlock ? "هذا التطبيق محظور" : "انتهى وقت التطبيق");
                    titleTv.setTextColor(Color.WHITE);
                    titleTv.setTextSize(26);
                    titleTv.setTypeface(fontBold);
                    titleTv.setGravity(Gravity.CENTER);
                    titleTv.setPadding(0, 0, 0, dp(10));
                    box.addView(titleTv);

                    if (customMessage != null && !customMessage.trim().isEmpty()) {
                        TextView msgTv = new TextView(service);
                        msgTv.setText(customMessage.trim());
                        msgTv.setTextColor(Color.parseColor("#9CA3AF"));
                        msgTv.setTextSize(14);
                        msgTv.setTypeface(fontReg);
                        msgTv.setGravity(Gravity.CENTER);
                        msgTv.setLineSpacing(dp(5), 1.0f);
                        msgTv.setPadding(dp(8), 0, dp(8), dp(24));
                        box.addView(msgTv);
                    } else {
                        titleTv.setPadding(0, 0, 0, dp(24));
                    }

                    LinearLayout timerCard = new LinearLayout(service);
                    timerCard.setOrientation(LinearLayout.VERTICAL);
                    timerCard.setGravity(Gravity.CENTER);
                    timerCard.setPadding(dp(20), dp(22), dp(20), dp(22));

                    GradientDrawable cardBg = new GradientDrawable();
                    cardBg.setColor(Color.parseColor("#0A0A0A"));
                    cardBg.setStroke(dp(1), Color.parseColor("#2A2A2A"));
                    cardBg.setCornerRadius(dp(18));
                    timerCard.setBackground(cardBg);

                    TextView timerLabelTv = new TextView(service);
                    timerLabelTv.setText(isPermanentBlock ? "حالة التطبيق" : "متبقي على الفتح");
                    timerLabelTv.setTextColor(Color.parseColor("#9CA3AF"));
                    timerLabelTv.setTextSize(13);
                    timerLabelTv.setTypeface(fontBold);
                    timerLabelTv.setGravity(Gravity.CENTER);
                    timerLabelTv.setPadding(0, 0, 0, dp(10));

                    appBlockedTimerTv = new TextView(service);
                    appBlockedTimerTv.setTextColor(Color.WHITE);
                    appBlockedTimerTv.setTextSize(isPermanentBlock ? 20 : 38);
                    appBlockedTimerTv.setTypeface(fontBold);
                    appBlockedTimerTv.setGravity(Gravity.CENTER);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && !isPermanentBlock) {
                        appBlockedTimerTv.setLetterSpacing(0.08f);
                    }

                    timerCard.addView(timerLabelTv);
                    timerCard.addView(appBlockedTimerTv);

                    LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                    );
                    cardLp.setMargins(0, 0, 0, dp(28));
                    box.addView(timerCard, cardLp);

                    TextView homeBtn = new TextView(service);
                    homeBtn.setText("الرئيسية  ←");
                    homeBtn.setTextColor(Color.BLACK);
                    homeBtn.setTextSize(15);
                    homeBtn.setTypeface(fontBold);
                    homeBtn.setGravity(Gravity.CENTER);
                    GradientDrawable pill = new GradientDrawable();
                    pill.setColor(Color.WHITE);
                    pill.setCornerRadius(dp(14));
                    homeBtn.setBackground(pill);
                    homeBtn.setPadding(dp(44), dp(13), dp(44), dp(13));
                    homeBtn.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            hideAppBlockedOverlay();
                            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
                        }
                    });
                    box.addView(homeBtn);

                    if (!isPermanentBlock
                            && blockedPkg != null && !blockedPkg.isEmpty()
                            && EmergencyPassManager.getRemainingPassesToday(service) > 0) {

                        final int remainingPasses = EmergencyPassManager.getRemainingPassesToday(service);

                        TextView emergencyBtn = new TextView(service);
                        emergencyBtn.setText("فتح طارئ 3 دقائق (متبقي " + remainingPasses + ")");
                        emergencyBtn.setTextColor(Color.WHITE);
                        emergencyBtn.setTextSize(14);
                        emergencyBtn.setTypeface(fontBold);
                        emergencyBtn.setGravity(Gravity.CENTER);

                        GradientDrawable emergencyBg = new GradientDrawable();
                        emergencyBg.setColor(Color.parseColor("#1F2937"));
                        emergencyBg.setStroke(dp(1), Color.parseColor("#374151"));
                        emergencyBg.setCornerRadius(dp(14));
                        emergencyBtn.setBackground(emergencyBg);
                        emergencyBtn.setPadding(dp(32), dp(12), dp(32), dp(12));

                        LinearLayout.LayoutParams emergencyLp = new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                        );
                        emergencyLp.setMargins(0, dp(12), 0, 0);

                        emergencyBtn.setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                if (EmergencyPassManager.grantEmergencyPass(service, blockedPkg)) {
                                    hideAppBlockedOverlay();

                                    if (emergencyRecheckTask != null) {
                                        mainHandler.removeCallbacks(emergencyRecheckTask);
                                        emergencyRecheckTask = null;
                                    }

                                    emergencyRecheckTask = new Runnable() {
                                        @Override
                                        public void run() {
                                            emergencyRecheckTask = null;
                                            try {
                                                if (!EmergencyPassManager.isTemporarilyAllowed(service, blockedPkg)) {
                                                    if (ContentFilterEngine.isBlockedApp(blockedPkg)) {
                                                        showAppBlockedOverlay(
                                                                "انتهى الفتح الطارئ. التطبيق محظور.",
                                                                true,
                                                                blockedPkg
                                                        );
                                                        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
                                                    }
                                                }
                                            } catch (Exception ignored) {
                                            }
                                        }
                                    };
                                    mainHandler.postDelayed(
                                            emergencyRecheckTask,
                                            EmergencyPassManager.PASS_DURATION_MS + 300L
                                    );
                                } else {
                                    Toast.makeText(service.getApplicationContext(),
                                            "لا يمكن منح فتح طارئ الآن",
                                            Toast.LENGTH_SHORT).show();
                                }
                            }
                        });

                        box.addView(emergencyBtn, emergencyLp);
                    }

                    RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(
                            RelativeLayout.LayoutParams.MATCH_PARENT,
                            RelativeLayout.LayoutParams.WRAP_CONTENT
                    );
                    lp.addRule(RelativeLayout.CENTER_IN_PARENT);
                    root.addView(box, lp);

                    int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                            ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE;

                    int flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR
                            | WindowManager.LayoutParams.FLAG_FULLSCREEN;

                    WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                            WindowManager.LayoutParams.MATCH_PARENT,
                            WindowManager.LayoutParams.MATCH_PARENT,
                            layoutFlag,
                            flags,
                            PixelFormat.TRANSLUCENT
                    );
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        params.layoutInDisplayCutoutMode =
                                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        params.layoutInDisplayCutoutMode =
                                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                    }

                    windowManager.addView(root, params);
                    appBlockedOverlay = root;

                    startAppBlockedCountdown(isPermanentBlock, blockedPkg);
                } catch (Exception ignored) {
                }
            }
        });
    }

    private void startAppBlockedCountdown(final boolean isPermanentBlock, final String blockedPkg) {
        if (appBlockedCountdownTask != null) {
            mainHandler.removeCallbacks(appBlockedCountdownTask);
        }
        if (isPermanentBlock) {
            if (appBlockedTimerTv != null) {
                appBlockedTimerTv.setText("محظور بأمر المشرف");
            }
            return;
        }
        appBlockedCountdownTask = new Runnable() {
            @Override
            public void run() {
                if (appBlockedOverlay == null || appBlockedTimerTv == null) return;

                long remMs = (blockedPkg != null && !blockedPkg.isEmpty())
                        ? SheikhPolicyManager.getRemainingAppCycleMs(service, blockedPkg)
                        : SheikhPolicyManager.getMsUntilMidnight();

                if (remMs <= 0L) {
                    hideAppBlockedOverlay();
                    return;
                }
                long totalSec = remMs / 1000L;
                long hrs = totalSec / 3600L;
                long mins = (totalSec % 3600L) / 60L;
                long secs = totalSec % 60L;
                appBlockedTimerTv.setText(String.format(Locale.US, "%02d : %02d : %02d", hrs, mins, secs));
                mainHandler.postDelayed(this, 1000);
            }
        };
        mainHandler.post(appBlockedCountdownTask);
    }

    public void hideAppBlockedOverlay() {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (appBlockedCountdownTask != null) {
                    mainHandler.removeCallbacks(appBlockedCountdownTask);
                    appBlockedCountdownTask = null;
                }
                try {
                    if (appBlockedOverlay != null && windowManager != null) {
                        if (appBlockedOverlay.getParent() != null) {
                            windowManager.removeView(appBlockedOverlay);
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    appBlockedOverlay = null;
                    appBlockedTimerTv = null;
                    // [تعديل] تصفير علم نافذة الحظر عند إخفائها
                    resetBlockDialogFlag();
                }
            }
        });
    }

    // ============================================================
    // Warning Sound
    // ============================================================

    public void playWarningSound() {
        long now = System.currentTimeMillis();
        if (now - lastSoundTime < 2000) return;
        lastSoundTime = now;

        try {
            MediaPlayer mp = MediaPlayer.create(
                    service,
                    Uri.parse("android.resource://" + service.getPackageName() + "/raw/alert_sound")
            );
            if (mp != null) {
                mp.setVolume(1.0f, 1.0f);
                mp.start();
                mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                    @Override
                    public void onCompletion(MediaPlayer mediaPlayer) {
                        mediaPlayer.release();
                    }
                });
            }
        } catch (Exception ignored) {
        }
    }

    // ============================================================
    // Visual Blur Overlay
    // ============================================================

    public void showRealBlurOverlay(float aiRisk, Bitmap screenSnapshot, boolean debugMode) {
        try {
            hideVisualBlurOverlay();
            if (windowManager == null) {
                if (screenSnapshot != null && !screenSnapshot.isRecycled()) {
                    screenSnapshot.recycle();
                }
                return;
            }

            RelativeLayout overlay = new RelativeLayout(service);
            ImageView imgBlur = new ImageView(service);
            imgBlur.setScaleType(ImageView.ScaleType.CENTER_CROP);

            if (screenSnapshot != null && !screenSnapshot.isRecycled()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    currentBlurBitmap = screenSnapshot;
                    imgBlur.setImageBitmap(screenSnapshot);
                    imgBlur.setRenderEffect(RenderEffect.createBlurEffect(95f, 95f, Shader.TileMode.CLAMP));
                } else {
                    Bitmap tiny = Bitmap.createScaledBitmap(screenSnapshot, 14, 28, true);
                    screenSnapshot.recycle();
                    currentBlurBitmap = tiny;
                    imgBlur.setImageBitmap(tiny);
                }
            } else {
                imgBlur.setBackgroundColor(Color.parseColor("#F20B101B"));
            }

            overlay.addView(imgBlur, new RelativeLayout.LayoutParams(-1, -1));
            View tint = new View(service);
            tint.setBackgroundColor(Color.parseColor("#88070B12"));
            overlay.addView(tint, new RelativeLayout.LayoutParams(-1, -1));

            LinearLayout textBox = new LinearLayout(service);
            textBox.setOrientation(LinearLayout.VERTICAL);
            textBox.setGravity(Gravity.CENTER);
            textBox.setPadding(dp(28), 0, dp(28), 0);

            TextView mainTv = new TextView(service);
            mainTv.setText("نعتقد أن هناك محتوى ضار يظهر على الشاشة تم منعه لحمايتك"
                    + (debugMode ? "\n(" + Math.round(aiRisk * 100) + "%)" : ""));
            mainTv.setTextColor(Color.WHITE);
            mainTv.setTextSize(21);
            mainTv.setTypeface(fontBold);
            mainTv.setShadowLayer(10f, 0f, 3f, Color.BLACK);
            mainTv.setGravity(Gravity.CENTER);
            mainTv.setPadding(0, 0, 0, dp(12));

            TextView subTv = new TextView(service);
            subTv.setText("إذا كنت تعتقد أننا قد أخطأنا يمكنك التواصل مع الدعم الرسمي عبر واتساب لتطوير التطبيق وجزاكم الله خيراً");
            subTv.setTextColor(Color.parseColor("#B8C0CC"));
            subTv.setTextSize(13);
            subTv.setTypeface(fontReg);
            subTv.setGravity(Gravity.CENTER);
            subTv.setLineSpacing(dp(4), 1.0f);

            subTv.setText("اسحب الشاشة في أي اتجاه لتجاوز المحتوى، أو اختر أحد الإجراءات بالأسفل");
            textBox.addView(mainTv);
            textBox.addView(subTv);

            LinearLayout btnRow = new LinearLayout(service);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            btnRow.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rowLp.topMargin = dp(20);

            TextView exitBtn = new TextView(service);
            exitBtn.setText("خروج للرئيسية");
            exitBtn.setTextColor(Color.WHITE);
            exitBtn.setTextSize(14);
            exitBtn.setTypeface(fontBold);
            exitBtn.setPadding(dp(18), dp(10), dp(18), dp(10));
            android.graphics.drawable.GradientDrawable exitBg = new android.graphics.drawable.GradientDrawable();
            exitBg.setColor(Color.parseColor("#DC2626"));
            exitBg.setCornerRadius(dp(12));
            exitBtn.setBackground(exitBg);
            exitBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    hideVisualBlurOverlay();
                    try { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME); } catch (Throwable ignored) {}
                }
            });

            TextView fpBtn = new TextView(service);
            fpBtn.setText("تحليل خاطئ");
            fpBtn.setTextColor(Color.WHITE);
            fpBtn.setTextSize(14);
            fpBtn.setTypeface(fontBold);
            fpBtn.setPadding(dp(18), dp(10), dp(18), dp(10));
            android.graphics.drawable.GradientDrawable fpBg = new android.graphics.drawable.GradientDrawable();
            fpBg.setColor(Color.parseColor("#334155"));
            fpBg.setCornerRadius(dp(12));
            fpBtn.setBackground(fpBg);
            LinearLayout.LayoutParams fpLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            fpLp.leftMargin = dp(12);
            fpBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    hideVisualBlurOverlay();
                    try {
                        android.widget.Toast.makeText(service.getApplicationContext(),
                                "تم تسجيل الملاحظة لتطوير دقة النموذج", android.widget.Toast.LENGTH_SHORT).show();
                    } catch (Throwable ignored) {}
                }
            });

            btnRow.addView(exitBtn);
            btnRow.addView(fpBtn, fpLp);
            textBox.addView(btnRow, rowLp);

            final float[] touchStart = new float[2];
            overlay.setOnTouchListener(new View.OnTouchListener() {
                @Override public boolean onTouch(View v, android.view.MotionEvent ev) {
                    if (ev.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                        touchStart[0] = ev.getRawX();
                        touchStart[1] = ev.getRawY();
                    } else if (ev.getAction() == android.view.MotionEvent.ACTION_UP) {
                        float dx = Math.abs(ev.getRawX() - touchStart[0]);
                        float dy = Math.abs(ev.getRawY() - touchStart[1]);
                        if (dx > dp(48) || dy > dp(48)) {
                            hideVisualBlurOverlay();
                            return true;
                        }
                    }
                    return false;
                }
            });

            RelativeLayout.LayoutParams tp = new RelativeLayout.LayoutParams(
                    RelativeLayout.LayoutParams.MATCH_PARENT,
                    RelativeLayout.LayoutParams.WRAP_CONTENT
            );
            tp.addRule(RelativeLayout.CENTER_IN_PARENT);
            overlay.addView(textBox, tp);

            int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    layoutFlag,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | WindowManager.LayoutParams.FLAG_FULLSCREEN,
                    PixelFormat.TRANSLUCENT
            );
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                params.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }

            windowManager.addView(overlay, params);
            visualBlurOverlay = overlay;
        } catch (Exception ignored) {
        }
    }

    public void hideVisualBlurOverlay() {
        Runnable r = new Runnable() {
            @Override public void run() {
                try {
                    if (visualBlurOverlay != null && windowManager != null) {
                        try {
                            if (visualBlurOverlay.getParent() != null) {
                                windowManager.removeViewImmediate(visualBlurOverlay);
                            }
                        } catch (Throwable ignored) {}
                        visualBlurOverlay = null;
                    }
                    if (currentBlurBitmap != null && !currentBlurBitmap.isRecycled()) {
                        currentBlurBitmap.recycle();
                        currentBlurBitmap = null;
                    }
                } catch (Throwable ignored) {}
            }
        };
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            r.run();
        } else if (mainHandler != null) {
            mainHandler.post(r);
        }
    }

    public void fadeOutAndHideVisualBlur(final Runnable onDone) {
        if (visualBlurOverlay != null) {
            visualBlurOverlay.animate()
                    .alpha(0f)
                    .setDuration(350)
                    .withEndAction(new Runnable() {
                        @Override
                        public void run() {
                            hideVisualBlurOverlay();
                            if (onDone != null) onDone.run();
                        }
                    })
                    .start();
        } else {
            hideVisualBlurOverlay();
            if (onDone != null) onDone.run();
        }
    }

    // ============================================================
    // Anti-Tamper Screen
    // ============================================================

    public void showTamperProtectionOverlay(final Runnable onBackgroundCleanup) {
        showTamperProtectionOverlay(false, onBackgroundCleanup);
    }

    public void showTamperProtectionOverlay(final boolean repeatedAttempts, final Runnable onBackgroundCleanup) {
        Runnable showTask = new Runnable() {
            @Override
            public void run() {
                if (windowManager == null) return;
                try {
                    if (tamperProtectionOverlay != null) {
                        if (!repeatedAttempts) return;
                        hideTamperProtectionOverlay();
                    }

                    DisplayMetrics dm = service.getResources().getDisplayMetrics();
                    RelativeLayout rootOverlay = new RelativeLayout(service);
                    rootOverlay.setBackgroundColor(Color.BLACK);
                    rootOverlay.setClickable(true);

                    LinearLayout mainBlock = new LinearLayout(service);
                    mainBlock.setOrientation(LinearLayout.VERTICAL);
                    mainBlock.setGravity(Gravity.CENTER_HORIZONTAL);
                    mainBlock.setPadding(dp(24), 0, dp(24), dp(36));

                    TextView titleTv = new TextView(service);
                    if (repeatedAttempts) {
                        titleTv.setText("تم رصد محاولات متعددة ومتكررة\nلتعطيل خدمة \"TheSalafikiller\"");
                        titleTv.setTextSize(24);
                    } else {
                        titleTv.setText("تم رصد محاولة لتعطيل\nأو إيقاف الخدمة لتطبيق \"TheSalafikiller\" لذلك منعناها");
                        titleTv.setTextSize(28);
                    }
                    titleTv.setTextColor(Color.WHITE);
                    titleTv.setTypeface(fontBold);
                    titleTv.setGravity(Gravity.CENTER);
                    titleTv.setLineSpacing(dp(6), 1.0f);

                    LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                    );
                    titleLp.setMargins(0, 0, 0, dp(16));
                    mainBlock.addView(titleTv, titleLp);

                    TextView msgTv = new TextView(service);
                    if (repeatedAttempts) {
                        msgTv.setText("جاهد نفسك، إنّما جاهد نفسك؛ قال الله تعالى:\n﴿ وَالَّذِينَ جَاهَدُوا فِينَا لَنَهْدِيَنَّهُمْ سُبُلَنَا ﴾\n\nاستعن بالله وشدّ حيلك وربنا يوفقك، فهذا الدرع وُضع لحمايتك من التراجع والضعف. وإن كان هناك عذر ضروري فتواصل مع الدعم الرسمي على واتساب.");
                        msgTv.setTextColor(Color.parseColor("#D1D5DB"));
                    } else {
                        msgTv.setText("للأسف لا يمكنك حذف التطبيق أو إيقاف الخدمة لأن نظام الحماية مفعّل بشكل دائم لضمان سلامتك الرقمية ومنع التلاعب بالإعدادات.\nإذا كان هناك سبب ضروري، يمكنك مراسلة الدعم الرسمي على واتساب.");
                        msgTv.setTextColor(Color.parseColor("#9CA3AF"));
                    }
                    msgTv.setTextSize(14);
                    msgTv.setTypeface(repeatedAttempts ? fontBold : fontReg);
                    msgTv.setGravity(Gravity.CENTER);
                    msgTv.setLineSpacing(dp(5), 1.0f);

                    LinearLayout.LayoutParams msgLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                    );
                    msgLp.setMargins(0, 0, 0, dp(28));
                    mainBlock.addView(msgTv, msgLp);

                    int pillWidth = (int) (dm.widthPixels * 0.56f);
                    int pillHeight = dp(46);

                    LinearLayout homeBtn = new LinearLayout(service);
                    homeBtn.setOrientation(LinearLayout.HORIZONTAL);
                    homeBtn.setGravity(Gravity.CENTER);
                    homeBtn.setClickable(true);
                    homeBtn.setFocusable(true);

                    GradientDrawable whitePill = new GradientDrawable();
                    whitePill.setColor(Color.WHITE);
                    whitePill.setCornerRadius(dp(14));
                    homeBtn.setBackground(whitePill);

                    TextView homeText = new TextView(service);
                    homeText.setText("الرئيسية  ←");
                    homeText.setTextColor(Color.BLACK);
                    homeText.setTextSize(15);
                    homeText.setTypeface(fontBold);
                    homeText.setGravity(Gravity.CENTER);
                    homeBtn.addView(homeText);

                    final long overlayShownAt = System.currentTimeMillis();
                    homeBtn.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (System.currentTimeMillis() - overlayShownAt < 1400) {
                                return;
                            }
                            hideTamperProtectionOverlay();
                            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
                        }
                    });

                    LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(pillWidth, pillHeight);
                    lp1.setMargins(0, 0, 0, dp(12));
                    mainBlock.addView(homeBtn, lp1);

                    LinearLayout supportBtn = new LinearLayout(service);
                    supportBtn.setOrientation(LinearLayout.HORIZONTAL);
                    supportBtn.setGravity(Gravity.CENTER);
                    supportBtn.setClickable(true);
                    supportBtn.setFocusable(true);

                    GradientDrawable darkPill = new GradientDrawable();
                    darkPill.setColor(Color.parseColor("#0A0A0A"));
                    darkPill.setStroke(dp(1), Color.parseColor("#2A2A2A"));
                    darkPill.setCornerRadius(dp(14));
                    supportBtn.setBackground(darkPill);

                    TextView supportText = new TextView(service);
                    supportText.setText("تحدث إلى فريقنا");
                    supportText.setTextColor(Color.WHITE);
                    supportText.setTextSize(14);
                    supportText.setTypeface(fontBold);
                    supportText.setGravity(Gravity.CENTER);

                    View chatIcon = createChatBubbleIconView();
                    LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(16), dp(16));
                    iconLp.setMargins(dp(8), dp(2), 0, 0);

                    supportBtn.addView(supportText);
                    supportBtn.addView(chatIcon, iconLp);

                    supportBtn.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (System.currentTimeMillis() - overlayShownAt < 1400) {
                                return;
                            }
                            hideTamperProtectionOverlay();
                            try {
                                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(SUPPORT_WHATSAPP_URL));
                                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                service.startActivity(i);
                            } catch (Exception ignored) {
                                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
                            }
                        }
                    });

                    mainBlock.addView(supportBtn, new LinearLayout.LayoutParams(pillWidth, pillHeight));

                    RelativeLayout.LayoutParams blockParams = new RelativeLayout.LayoutParams(
                            RelativeLayout.LayoutParams.MATCH_PARENT,
                            RelativeLayout.LayoutParams.WRAP_CONTENT
                    );
                    blockParams.addRule(RelativeLayout.CENTER_IN_PARENT);
                    rootOverlay.addView(mainBlock, blockParams);

                    int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                            ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE;

                    WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                            WindowManager.LayoutParams.MATCH_PARENT,
                            WindowManager.LayoutParams.MATCH_PARENT,
                            layoutFlag,
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                                    | WindowManager.LayoutParams.FLAG_FULLSCREEN,
                            PixelFormat.TRANSLUCENT
                    );
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        params.layoutInDisplayCutoutMode =
                                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                    }

                    windowManager.addView(rootOverlay, params);
                    tamperProtectionOverlay = rootOverlay;

                    if (onBackgroundCleanup != null) {
                        onBackgroundCleanup.run();
                    }
                } catch (Exception ignored) {
                }
            }
        };

        if (Looper.myLooper() == Looper.getMainLooper()) {
            showTask.run();
        } else {
            mainHandler.post(showTask);
        }
    }

    private View createChatBubbleIconView() {
        return new View(service) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF rect = new RectF();
            private final Path tailPath = new Path();

            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                float w = getWidth();
                float h = getHeight();
                float stroke = Math.max(2f, w * 0.09f);

                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(Color.WHITE);
                paint.setStrokeWidth(stroke);
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setStrokeCap(Paint.Cap.ROUND);

                float pad = stroke;
                float boxBottom = h * 0.74f;
                rect.set(pad, pad, w - pad, boxBottom);
                canvas.drawRoundRect(rect, w * 0.16f, w * 0.16f, paint);

                tailPath.reset();
                tailPath.moveTo(w * 0.30f, boxBottom);
                tailPath.lineTo(w * 0.22f, h - pad);
                tailPath.lineTo(w * 0.48f, boxBottom);
                canvas.drawPath(tailPath, paint);
            }
        };
    }

    public void hideTamperProtectionOverlay() {
        try {
            if (tamperProtectionOverlay != null && windowManager != null) {
                if (tamperProtectionOverlay.getParent() != null) {
                    windowManager.removeView(tamperProtectionOverlay);
                }
                tamperProtectionOverlay = null;
            }
        } catch (Exception ignored) {
        }
    }

    // ============================================================
    // Floating Warning
    // ============================================================

    public void showFloatingWarning(final boolean debugMode) {
        showFloatingWarning(debugMode, null);
    }

    public void showFloatingWarning(final boolean debugMode, final Runnable onBackgroundCleanup) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (isFloatingWarningActive || windowManager == null) return;
                isFloatingWarningActive = true;

                try {
                    final String selectedVideoName = getNextAlternatingVideoName();

                    final RelativeLayout screenOverlay = new RelativeLayout(service);
                    screenOverlay.setBackgroundColor(Color.parseColor("#E6000000"));
                    screenOverlay.setClickable(true);

                    final TextView codeBadge = new TextView(service);
                    codeBadge.setId(ID_CODE_BADGE);
                    codeBadge.setText("< / >");
                    codeBadge.setTextColor(Color.WHITE);
                    codeBadge.setTextSize(68);
                    codeBadge.setTypeface(fontBold);
                    codeBadge.setGravity(Gravity.CENTER);
                    codeBadge.setAlpha(0f);
                    codeBadge.setTranslationY(-dp(120));

                    RelativeLayout.LayoutParams badgeParams = new RelativeLayout.LayoutParams(
                            RelativeLayout.LayoutParams.MATCH_PARENT,
                            RelativeLayout.LayoutParams.WRAP_CONTENT
                    );
                    badgeParams.addRule(RelativeLayout.ALIGN_PARENT_TOP);
                    badgeParams.setMargins(0, dp(34), 0, 0);
                    screenOverlay.addView(codeBadge, badgeParams);

                    final LinearLayout videoBlock = new LinearLayout(service);
                    videoBlock.setId(ID_VIDEO_BLOCK);
                    videoBlock.setOrientation(LinearLayout.VERTICAL);
                    videoBlock.setGravity(Gravity.CENTER);
                    videoBlock.setAlpha(0f);
                    videoBlock.setTranslationY(-dp(55));

                    final TextureView textureView = new TextureView(service);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        textureView.setOutlineProvider(new ViewOutlineProvider() {
                            @Override
                            public void getOutline(View view, Outline outline) {
                                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), 60);
                            }
                        });
                        textureView.setClipToOutline(true);
                    }

                    DisplayMetrics metrics = service.getResources().getDisplayMetrics();
                    int videoWidth = (int) (metrics.widthPixels * 0.86);
                    int videoHeight = (int) (videoWidth * 0.58);

                    videoBlock.addView(textureView, new LinearLayout.LayoutParams(videoWidth, videoHeight));

                    RelativeLayout.LayoutParams videoParams = new RelativeLayout.LayoutParams(
                            RelativeLayout.LayoutParams.MATCH_PARENT,
                            RelativeLayout.LayoutParams.WRAP_CONTENT
                    );
                    videoParams.addRule(RelativeLayout.CENTER_IN_PARENT);
                    screenOverlay.addView(videoBlock, videoParams);

                    TextView txtDev = new TextView(service);
                    txtDev.setId(ID_DEV_FOOTER);
                    txtDev.setText("Encryption protected by; Omar Abdel Tawab Saleh");
                    txtDev.setTextColor(Color.GRAY);
                    txtDev.setTextSize(12);
                    txtDev.setTypeface(fontBold);
                    txtDev.setGravity(Gravity.CENTER);

                    RelativeLayout.LayoutParams devParams = new RelativeLayout.LayoutParams(
                            RelativeLayout.LayoutParams.MATCH_PARENT,
                            RelativeLayout.LayoutParams.WRAP_CONTENT
                    );
                    devParams.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
                    devParams.setMargins(0, 0, 0, dp(24));
                    screenOverlay.addView(txtDev, devParams);

                    final LinearLayout topVersesBlock = new LinearLayout(service);
                    topVersesBlock.setOrientation(LinearLayout.VERTICAL);
                    topVersesBlock.setGravity(Gravity.CENTER);
                    topVersesBlock.setPadding(dp(22), dp(8), dp(22), dp(8));
                    topVersesBlock.setAlpha(0f);
                    topVersesBlock.setTranslationY(-dp(85));

                    TextView txt1 = createWarningText("تذكر وقوفك بين يدي الله", 24, fontBold, 0, 0, 0, dp(22));
                    TextView txt3 = createWarningText("إِنَّ الَّذِينَ يَخْشَوْنَ رَبَّهُمْ بِالْغَيْبِ لَهُمْ مَغْفِرَةٌ وَأَجْرٌ كَبِيرٌ", 21, fontBold, 0, 0, 0, 0);
                    txt3.setLineSpacing(dp(4), 1.0f);
                    txt1.setAlpha(1f);
                    txt1.setTranslationY(0f);
                    txt3.setAlpha(1f);
                    txt3.setTranslationY(0f);
                    topVersesBlock.addView(txt1);
                    topVersesBlock.addView(txt3);

                    RelativeLayout.LayoutParams topVersesParams = new RelativeLayout.LayoutParams(
                            RelativeLayout.LayoutParams.MATCH_PARENT,
                            RelativeLayout.LayoutParams.MATCH_PARENT
                    );
                    topVersesParams.addRule(RelativeLayout.BELOW, ID_CODE_BADGE);
                    topVersesParams.addRule(RelativeLayout.ABOVE, ID_VIDEO_BLOCK);
                    screenOverlay.addView(topVersesBlock, topVersesParams);

                    final LinearLayout bottomVersesBlock = new LinearLayout(service);
                    bottomVersesBlock.setOrientation(LinearLayout.VERTICAL);
                    bottomVersesBlock.setGravity(Gravity.CENTER);
                    bottomVersesBlock.setPadding(dp(22), dp(8), dp(22), dp(8));
                    bottomVersesBlock.setAlpha(0f);
                    bottomVersesBlock.setTranslationY(-dp(40));

                    TextView txt4 = createWarningText("وَالَّذِينَ جَاهَدُوا فِينَا لَنَهْدِيَنَّهُمْ سُبُلَنَا", 21, fontBold, 0, 0, 0, dp(22));
                    TextView txt2 = createWarningText("قاوم جاهد نفسك", 22, fontBold, 0, 0, 0, 0);
                    txt4.setAlpha(1f);
                    txt4.setTranslationY(0f);
                    txt2.setAlpha(1f);
                    txt2.setTranslationY(0f);
                    bottomVersesBlock.addView(txt4);
                    bottomVersesBlock.addView(txt2);

                    RelativeLayout.LayoutParams bottomVersesParams = new RelativeLayout.LayoutParams(
                            RelativeLayout.LayoutParams.MATCH_PARENT,
                            RelativeLayout.LayoutParams.MATCH_PARENT
                    );
                    bottomVersesParams.addRule(RelativeLayout.BELOW, ID_VIDEO_BLOCK);
                    bottomVersesParams.addRule(RelativeLayout.ABOVE, ID_DEV_FOOTER);
                    screenOverlay.addView(bottomVersesBlock, bottomVersesParams);

                    int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                            ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE;

                    final WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                            WindowManager.LayoutParams.MATCH_PARENT,
                            WindowManager.LayoutParams.MATCH_PARENT,
                            layoutFlag,
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                                    | WindowManager.LayoutParams.FLAG_FULLSCREEN,
                            PixelFormat.TRANSLUCENT
                    );
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        params.layoutInDisplayCutoutMode =
                                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                    }

                    windowManager.addView(screenOverlay, params);

                    if (onBackgroundCleanup != null) {
                        mainHandler.postDelayed(onBackgroundCleanup, 250);
                    }

                    final DecelerateInterpolator easeOut = new DecelerateInterpolator(1.8f);

                    final Runnable animateSyncedEntrance = new Runnable() {
                        @Override
                        public void run() {
                            codeBadge.animate()
                                    .alpha(1f)
                                    .translationY(0f)
                                    .setDuration(360L)
                                    .setInterpolator(easeOut)
                                    .start();

                            topVersesBlock.animate()
                                    .alpha(1f)
                                    .translationY(0f)
                                    .setStartDelay(130L)
                                    .setDuration(380L)
                                    .setInterpolator(easeOut)
                                    .start();

                            videoBlock.animate()
                                    .alpha(1f)
                                    .translationY(0f)
                                    .setStartDelay(260L)
                                    .setDuration(380L)
                                    .setInterpolator(easeOut)
                                    .start();

                            bottomVersesBlock.animate()
                                    .alpha(1f)
                                    .translationY(0f)
                                    .setStartDelay(430L)
                                    .setDuration(360L)
                                    .setInterpolator(easeOut)
                                    .start();
                        }
                    };

                    final MediaPlayer[] videoPlayer = new MediaPlayer[1];
                    final Surface[] videoSurface = new Surface[1];

                    final Runnable dismissOverlay = new Runnable() {
                        @Override
                        public void run() {
                            try {
                                if (videoPlayer[0] != null) {
                                    videoPlayer[0].stop();
                                    videoPlayer[0].release();
                                    videoPlayer[0] = null;
                                }
                                if (videoSurface[0] != null) {
                                    videoSurface[0].release();
                                    videoSurface[0] = null;
                                }
                            } catch (Exception ignored) {
                            }
                            screenOverlay.animate().alpha(0f).setDuration(220L).withEndAction(new Runnable() {
                                @Override
                                public void run() {
                                    try {
                                        if (screenOverlay.getParent() != null) {
                                            windowManager.removeView(screenOverlay);
                                        }
                                    } catch (Exception ignored) {
                                    }
                                    isFloatingWarningActive = false;
                                }
                            }).start();
                            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
                        }
                    };

                    textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                        @Override
                        public void onSurfaceTextureAvailable(SurfaceTexture surfaceTexture, int width, int height) {
                            try {
                                int resId = service.getResources().getIdentifier(
                                        selectedVideoName, "raw", service.getPackageName());
                                if (resId == 0) {
                                    String fallbackName = VIDEO_PRIMARY.equals(selectedVideoName)
                                            ? VIDEO_SECONDARY : VIDEO_PRIMARY;
                                    resId = service.getResources().getIdentifier(
                                            fallbackName, "raw", service.getPackageName());
                                }
                                if (resId == 0) {
                                    if (debugMode) {
                                        Toast.makeText(service.getApplicationContext(),
                                                "❌ ملف الفيديو غير موجود في res/raw!",
                                                Toast.LENGTH_LONG).show();
                                    }
                                    animateSyncedEntrance.run();
                                    mainHandler.postDelayed(dismissOverlay, 3500);
                                    return;
                                }

                                MediaPlayer mp = new MediaPlayer();
                                videoPlayer[0] = mp;
                                Surface s = new Surface(surfaceTexture);
                                videoSurface[0] = s;
                                mp.setSurface(s);

                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                                    mp.setAudioAttributes(new AudioAttributes.Builder()
                                            .setUsage(AudioAttributes.USAGE_MEDIA)
                                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                                            .build());
                                }

                                mp.setDataSource(service,
                                        Uri.parse("android.resource://" + service.getPackageName() + "/" + resId));

                                mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                                    @Override
                                    public void onPrepared(MediaPlayer mediaPlayer) {
                                        mediaPlayer.setVolume(1.0f, 1.0f);
                                        mediaPlayer.start();
                                        animateSyncedEntrance.run();
                                    }
                                });
                                mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                                    @Override
                                    public void onCompletion(MediaPlayer mediaPlayer) {
                                        dismissOverlay.run();
                                    }
                                });
                                mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                                    @Override
                                    public boolean onError(MediaPlayer mediaPlayer, int what, int extra) {
                                        animateSyncedEntrance.run();
                                        mainHandler.postDelayed(dismissOverlay, 3500);
                                        return true;
                                    }
                                });
                                mp.prepareAsync();
                            } catch (Exception e) {
                                animateSyncedEntrance.run();
                                mainHandler.postDelayed(dismissOverlay, 3500);
                            }
                        }

                        @Override
                        public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
                        }

                        @Override
                        public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                            try {
                                if (videoPlayer[0] != null) {
                                    videoPlayer[0].release();
                                    videoPlayer[0] = null;
                                }
                                if (videoSurface[0] != null) {
                                    videoSurface[0].release();
                                    videoSurface[0] = null;
                                }
                            } catch (Exception ignored) {
                            }
                            return true;
                        }

                        @Override
                        public void onSurfaceTextureUpdated(SurfaceTexture st) {
                        }
                    });

                } catch (Exception e) {
                    isFloatingWarningActive = false;
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
                }
            }
        });
    }

    private TextView createWarningText(String text, float size, Typeface font, int l, int t, int r, int b) {
        TextView tv = new TextView(service);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(size);
        tv.setTypeface(font);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(l, t, r, b);
        tv.setAlpha(0f);
        tv.setTranslationY(-40f);
        return tv;
    }

    public void hideAll() {
        hideChevronCascadeOverlay();
        hideVisualBlurOverlay();
        hideTamperProtectionOverlay();
        hideDeviceLockOverlay();
        hideAppBlockedOverlay();
        isFloatingWarningActive = false;
    }
}