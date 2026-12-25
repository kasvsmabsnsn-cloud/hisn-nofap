package com.my.newproject;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

public class MyAccessibilityService extends AccessibilityService implements RemoteControlManager.DisableCommandReceiver {

    // ============================================================
    // [تعديل 1] متغيرات منع وميض نافذة الحظر
    // ============================================================
    private long lastBlockTimestamp = 0L;
    private volatile boolean isBlockDialogVisible = false;

    // إبقاء وضع التشخيص والرادار مغلقاً في الإنتاج
    private static final boolean DEBUG_MODE = false;
    private static final boolean DIAG_TOAST_ENABLED = false;

    private static final long HEARTBEAT_INTERVAL_MS = 1200;
    // مهلة التصعيد لقفل شاشة النظام من المحاولة الثانية (15 ثانية)
    private static final long TAMPER_WINDOW_MS = 15000;
    // مهلة القفل الاستباقي لقائمة إمكانية الوصول بعد أول محاولة تلاعب (30 ثانية)
    private static final long PREEMPTIVE_ACCESSIBILITY_LOCK_MS = 30000;

    private static final String CHANNEL_ID = "GuardChannel";
    private static final String WARNING_CHANNEL_ID = "WarningChannel";
    private static final String MY_APP_NAME = "TheSalafikiller";
    private static final String INSTAPAY_PACKAGE = "com.egyptianbanks.instapay";

    // 1. قفل ذري موحد لمنع تكرار الحظر مرتين في نفس اللحظة (TOCTOU Race Condition fix)
    private static final Object BLOCK_LOCK = new Object();
    private static volatile long lastGlobalBlockElapsed = 0L;
    private static final long GLOBAL_BLOCK_COOLDOWN_MS = 2800L;

    // 2. تخزين آخر شاشة مفتوحة داخل تطبيق Google لتمييز Gemini عن البحث العادي
    private static volatile String lastGoogleWindowClass = "";
    private static volatile long lastTextScanElapsed = 0L;
    private static final long TEXT_SCAN_THROTTLE_MS = 450L;

    private volatile boolean isAiInitStarted = false;
    private volatile boolean isAiReady = false;
    private volatile String currentActivePackage = "";

    private long lastBlockTime = 0;
    private long lastScanTime = 0;
    private long lastFirebaseSync = 0;
    private int blockCounter = 0;

    // عداد المحاولات المتكررة + القفل الاستباقي لقائمة إمكانية الوصول
    private int tamperAttemptCount = 0;
    private long firstTamperAttemptTime = 0;
    private long accessibilityPreemptiveLockUntil = 0;
    private volatile boolean isRepeatedTamperPending = false;
    private volatile boolean isRecentsPurging = false;
    private long lastRepeatedOverlayShownTime = 0;

    // Throttle للمصائد واهتزاز منع الحذف
    private long lastSafeModeCheckTime = 0;
    private long lastTamperAlertTime = 0;
    private long lastPrivateDnsTrapTime = 0;
    private long lastUltraPowerTrapTime = 0;

    private boolean isVisualExitPending = false;

    private WindowManager windowManager;
    private PowerManager powerManager;
    private GuardOverlayManager overlayManager;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    // ============================================================
    // Atomic Global Block Lock (TOCTOU Race Condition Fix)
    // ============================================================

    private boolean tryAcquireGlobalBlockLock() {
        synchronized (BLOCK_LOCK) {
            if (overlayManager != null && overlayManager.isFloatingWarningActive()) {
                return false;
            }
            long now = SystemClock.elapsedRealtime();
            if (now - lastGlobalBlockElapsed < GLOBAL_BLOCK_COOLDOWN_MS) {
                return false;
            }
            lastGlobalBlockElapsed = now;
            return true;
        }
    }

    // ============================================================
    // Gemini Context Detection (com.google.android.googlequicksearchbox)
    // ============================================================

    private boolean isGeminiContext(AccessibilityEvent event, String pkg) {
        if (!"com.google.android.googlequicksearchbox".equals(pkg)) {
            return false;
        }
        CharSequence clsCs = (event != null) ? event.getClassName() : null;
        String cls = (clsCs != null) ? clsCs.toString().toLowerCase(Locale.US) : "";

        // تحديث الشاشة النشطة داخل تطبيق Google عند تغير النافذة
        if (event != null && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && !cls.isEmpty()) {
            lastGoogleWindowClass = cls;
        }

        return cls.contains("robin") || cls.contains("gemini") || cls.contains("assistant")
                || lastGoogleWindowClass.contains("robin")
                || lastGoogleWindowClass.contains("gemini")
                || lastGoogleWindowClass.contains("assistant");
    }

    // ============================================================
    // Optional Diagnostic Helper (Controlled by DIAG_TOAST_ENABLED)
    // ============================================================

    private void explainCurrentMonitoring(String stage, String eventPkg, String topPkg, String nodeText) {
        if (!DIAG_TOAST_ENABLED) return;

        String activePkg = (topPkg != null && !topPkg.isEmpty()) ? topPkg : eventPkg;
        if (activePkg == null || activePkg.isEmpty()) activePkg = "غير معروف";

        String mode;
        if (activePkg.equals(getPackageName())) {
            mode = "متوقف (تطبيق الحماية نفسه)";
        } else if (INSTAPAY_PACKAGE.equals(activePkg)) {
            mode = "معفى بالكامل (InstaPay)";
        } else if (RemoteControlManager.isRemotelyPaused(this)) {
            mode = "متوقف مؤقتاً عن بُعد (Paused)";
        } else if (ContentFilterEngine.isExcludedApp(activePkg)) {
            mode = "مستثنى (SMS / Truecaller / النظام)";
        } else if (isLauncher(activePkg)) {
            mode = "معتبر لانشر/نظام -> تم تخطي المراقبة";
        } else if (isSystemControlPackage(activePkg)) {
            mode = "مسار حماية الإعدادات ومنع التلاعب";
        } else if (ContentFilterEngine.isBrowserPackage(activePkg)) {
            mode = "مراقَب كمتصفح (فحص موسّع + دومينات)";
        } else {
            mode = "مراقَب كتطبيق عادي (فحص صارم + دومينات)";
        }

        String clean = (nodeText == null) ? "" : nodeText.replaceAll("\\s+", " ").trim();
        String preview = clean.isEmpty()
                ? "[لا يوجد نص مقروء من الشجرة]"
                : (clean.length() > 50 ? clean.substring(0, 50) + "..." : clean);

        final String msg = "[" + stage + "] أنا في: " + activePkg
                + "\nالوضع: " + mode
                + "\nالنص (" + clean.length() + "): " + preview;

        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    // ============================================================
    // Visual Guard Toggle & Heartbeat
    // ============================================================

    private boolean isVisualGuardEnabled() {
        SharedPreferences prefs = getSharedPreferences("killer_control", MODE_PRIVATE);
        return prefs.getBoolean("visual_guard_enabled", false);
    }

    private final Runnable visualHeartbeatRunnable = new Runnable() {
        @Override
        public void run() {
            try {
                if (shouldRunVisualHeartbeat()) {
                    if (!isAiInitStarted) {
                        isAiInitStarted = true;
                        new Thread(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    NsfwClassifier.init(MyAccessibilityService.this);
                                    isAiReady = true;
                                    if (DEBUG_MODE) {
                                        mainHandler.post(new Runnable() {
                                            @Override
                                            public void run() {
                                                Toast.makeText(getApplicationContext(),
                                                        "🧠 محرك رصد الصور جاهز الآن",
                                                        Toast.LENGTH_SHORT).show();
                                            }
                                        });
                                    }
                                } catch (final Exception e) {
                                    isAiInitStarted = false;
                                    isAiReady = false;
                                    if (DEBUG_MODE) {
                                        mainHandler.post(new Runnable() {
                                            @Override
                                            public void run() {
                                                Toast.makeText(getApplicationContext(),
                                                        "❌ فشل تحميل الموديل: " + e.getMessage(),
                                                        Toast.LENGTH_LONG).show();
                                            }
                                        });
                                    }
                                }
                            }
                        }).start();
                    } else if (isAiReady) {
                        VisualGuardEngine.scanScreen(
                                MyAccessibilityService.this,
                                new VisualGuardEngine.VisualCallback() {
                                    @Override
                                    public void onResult(final boolean isNsfw, final float aiRisk, final Bitmap blurSnapshot) {
                                        if (isNsfw) {
                                            mainHandler.post(new Runnable() {
                                                @Override
                                                public void run() {
                                                    triggerVisualBlurAndHomeExit(aiRisk, blurSnapshot);
                                                }
                                            });
                                        } else if (blurSnapshot != null && !blurSnapshot.isRecycled()) {
                                            blurSnapshot.recycle();
                                        }
                                    }
                                }
                        );
                    }
                }
            } catch (Exception ignored) {
            } finally {
                mainHandler.postDelayed(this, HEARTBEAT_INTERVAL_MS);
            }
        }
    };

    // ============================================================
    // Policy Heartbeat (كل 5 ثواني: عداد الاستخدام + فرض القفل فوراً)
    // ============================================================

    private static final long POLICY_TICK_MS = 5000L;

    private final Runnable policyHeartbeatRunnable = new Runnable() {
        @Override
        public void run() {
            try {
                boolean screenOn = powerManager == null
                        || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH
                        ? powerManager.isInteractive()
                        : powerManager.isScreenOn());

                if (screenOn && !RemoteControlManager.isRemotelyPaused(MyAccessibilityService.this)) {
                    SheikhPolicyManager.addUsageTick(MyAccessibilityService.this, currentActivePackage, POLICY_TICK_MS);
                    enforcePoliciesNow(currentActivePackage);
                }
            } catch (Exception ignored) {
            } finally {
                mainHandler.postDelayed(this, POLICY_TICK_MS);
            }
        }
    };

    private boolean enforcePoliciesNow(String activePkg) {
        if (overlayManager == null) return false;

        if (RemoteControlManager.isRemotelyPaused(this)) {
            overlayManager.hideDeviceLockOverlay();
            overlayManager.hideAppBlockedOverlay();
            return false;
        }

        // 1. قفل الهاتف بالكامل (مؤقت أو انتهاء الحد اليومي) مع استثناء المكالمات
        boolean remoteLocked = SheikhPolicyManager.isDeviceRemotelyLocked(this);
        boolean dailyExceeded = SheikhPolicyManager.isGlobalDailyLimitExceeded(this);
        if (remoteLocked || dailyExceeded) {
            if (!SheikhPolicyManager.isCallOrEmergencyPackage(activePkg)) {
                overlayManager.showDeviceLockOverlay(
                        SheikhPolicyManager.getDeviceLockMessage(this),
                        !remoteLocked && dailyExceeded
                );
                return true;
            }
            return false;
        } else {
            overlayManager.hideDeviceLockOverlay();
        }

        // 2. قفل تطبيق معين (محظور أو انتهى وقته)
        if (activePkg == null || activePkg.isEmpty()
                || activePkg.equals(getPackageName())
                || INSTAPAY_PACKAGE.equals(activePkg)
                || isLauncher(activePkg)
                || isSystemControlPackage(activePkg)
                || SheikhPolicyManager.isCallOrEmergencyPackage(activePkg)) {
            overlayManager.hideAppBlockedOverlay();
            return false;
        }

        // تذكرة الطوارئ (3 دقائق)
        if (EmergencyPassManager.isTemporarilyAllowed(this, activePkg)) {
            overlayManager.hideAppBlockedOverlay();
            return false;
        }

        if (SheikhPolicyManager.isAppBlockedOrLimitExceeded(this, activePkg)) {
            DeviceOwnerController.setAppSuspended(this, activePkg, true);
            boolean isPerm = SheikhPolicyManager.isAppPermanentlyBlocked(this, activePkg);
            String msg = SheikhPolicyManager.getAppRuleMessage(this, activePkg);
            overlayManager.showAppBlockedOverlay(msg, isPerm, activePkg);
            return true;
        } else {
            overlayManager.hideAppBlockedOverlay();
            return false;
        }
    }

    private boolean shouldRunVisualHeartbeat() {
        if (!isVisualGuardEnabled()) return false;
        if (isVisualExitPending || isRecentsPurging) return false;
        if (overlayManager != null && (overlayManager.isFloatingWarningActive()
                || overlayManager.isTamperOverlayShowing()
                || overlayManager.isVideoReminderShowing())) {
            return false;
        }
        if (RemoteControlManager.isRemotelyPaused(this)) return false;
        if (System.currentTimeMillis() - lastBlockTime < 2500) return false;

        if (powerManager != null) {
            boolean isScreenOn = Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH
                    ? powerManager.isInteractive()
                    : powerManager.isScreenOn();
            if (!isScreenOn) return false;
        }

        String pkg = currentActivePackage;
        if (pkg == null || pkg.isEmpty()) return false;
        if (INSTAPAY_PACKAGE.equals(pkg)) return false;
        if (ContentFilterEngine.isExcludedApp(pkg) || isLauncher(pkg) || pkg.equals(getPackageName())) return false;
        if (isSystemControlPackage(pkg)) return false;

        return true;
    }

    // ============================================================
    // Service Connection & Events
    // ============================================================

    @Override
    protected void onServiceConnected() {
        DeviceOwnerController.registerAccessibilityWatchdog(this);
        super.onServiceConnected();

        // تعديل على إعدادات الـ XML الحالية بدل مسحها بـ new
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) {
            info = new AccessibilityServiceInfo();
        }
        info.eventTypes = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                | AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                | AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
                | AccessibilityEvent.TYPE_VIEW_CLICKED
                | AccessibilityEvent.TYPE_VIEW_LONG_CLICKED;
        info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC;
        info.notificationTimeout = 0;
        info.flags = AccessibilityServiceInfo.DEFAULT
                | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
        setServiceInfo(info);

        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        overlayManager = new GuardOverlayManager(this, windowManager, mainHandler);

        RemoteControlManager.registerActiveService(this);
        RemoteControlManager.startRealtimeCommandStream(this);

        startForegroundServiceWithNotification();
        ContentFilterEngine.loadCachedRemoteBlacklist(this);
        RemoteControlManager.syncWithFirebase(this);
        ContentFilterEngine.syncRemoteBlacklist(this);

        // تحميل نموذج النصوص ومزامنته في الخلفية بدون تعطيل الثريد الرئيسي
        final android.content.Context appCtx = getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                TextContextJudge.ensureLoaded(appCtx);
                TextContextJudge.syncFromFirebase(
                        appCtx,
                        "https://raw.githubusercontent.com/kasvsmabsnsn-cloud/Thesalafikiller.web.app/refs/heads/main/text_model.json"
                );
            }
        }).start();

        mainHandler.removeCallbacks(visualHeartbeatRunnable);
        mainHandler.postDelayed(visualHeartbeatRunnable, HEARTBEAT_INTERVAL_MS);

        // ============================================================
        // ربط SheikhPolicyManager: مستمع التحديثات + مؤقت الـ 5 ثواني
        // ============================================================
        SheikhPolicyManager.setListener(new SheikhPolicyManager.PolicyChangeListener() {
            @Override
            public void onPolicyUpdated() {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        enforcePoliciesNow(currentActivePackage);
                    }
                });
            }
        });

        mainHandler.removeCallbacks(policyHeartbeatRunnable);
        mainHandler.postDelayed(policyHeartbeatRunnable, POLICY_TICK_MS);
    }

    // ============================================================
    // [تعديل 2] onAccessibilityEvent: منع الوميض عبر الاعتماد على
    // TYPE_WINDOW_STATE_CHANGED فقط لفحص حظر التطبيقات + throttling
    // مع الحفاظ على كل المنطق القديم للفحص (محتوى/إعدادات/مصائد...)
    // ============================================================
    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || overlayManager == null) return;

        // [تعديل 2-أ] فلتر أساسي: لا نعالج إلا تغيير النوافذ + تغيير المحتوى (للنصوص)
        // (نُبقي TYPE_WINDOW_CONTENT_CHANGED لأن فحص المحتوى النصي يعتمد عليه، لكن سنمنع
        //  فحص حظر التطبيقات (showAppBlockedOverlay) من العمل داخله فقط)
        int evType = event.getEventType();

        String packageName = event.getPackageName() != null
                ? event.getPackageName().toString()
                : "";

        if (packageName.isEmpty()) {
            return;
        }

        // [تعديل 2-ب] تجاهل تطبيقنا + نظام + كيبورد مبكراً (يمنع الوميض)
        if (packageName.equals(getPackageName())
                || packageName.equals("com.android.systemui")
                || packageName.contains("inputmethod")
                || packageName.contains("keyboard")) {
            // نُبقي المنطق القديم يعمل للـ INSTAPAY في الأسفل (لأنه قد يأتي من non-window events)
            if (!INSTAPAY_PACKAGE.equals(packageName)) {
                return;
            }
        }

        // [تعديل 2-ج] حماية نافذة الحظر: إذا كانت نافذة الحظر مفتوحة بالفعل -> تجاهل
        if (isBlockDialogVisible) {
            return;
        }

        // استثناء Gemini: لا نطرد المستخدم عند السكرول داخل Gemini
        if (isGeminiContext(event, packageName)) return;

        if (INSTAPAY_PACKAGE.equals(packageName)) {
            currentActivePackage = packageName;
            overlayManager.hideVisualBlurOverlay();
            return;
        }

        if (DIAG_TOAST_ENABLED) {
            explainCurrentMonitoring("EVT", packageName, currentActivePackage, "");
        }

        long now = System.currentTimeMillis();
        if (now - lastFirebaseSync > 60000) {
            lastFirebaseSync = now;
            RemoteControlManager.syncWithFirebase(this);
            ContentFilterEngine.syncRemoteBlacklist(this);
        }

        if (RemoteControlManager.isRemotelyPaused(this)) {
            overlayManager.hideVisualBlurOverlay();
            overlayManager.hideTamperProtectionOverlay();
            overlayManager.hideVideoReminderOverlayImmediate();
            isRepeatedTamperPending = false;
            isRecentsPurging = false;
            return;
        }

        boolean screenInteractive = powerManager == null
                || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH
                ? powerManager.isInteractive()
                : powerManager.isScreenOn());

        // === [إصلاح فخ isRepeatedTamperPending] لا نطلق الشاشة فوق تطبيق عادي (واتساب/شات) ===
        if (isRepeatedTamperPending && screenInteractive && (now - lastRepeatedOverlayShownTime > 1200)) {
            boolean shouldFireOverlay = false;
            try {
                AccessibilityNodeInfo peekRoot = getRootInActiveWindow();
                String peekPkg = (peekRoot != null && peekRoot.getPackageName() != null)
                        ? peekRoot.getPackageName().toString()
                        : "";
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O && peekRoot != null) {
                    peekRoot.recycle();
                }
                shouldFireOverlay = !peekPkg.isEmpty()
                        && (isSystemControlPackage(peekPkg)
                            || isLauncher(peekPkg)
                            || "com.android.systemui".equals(peekPkg)
                            || "android".equals(peekPkg));
            } catch (Exception ignored) {
                shouldFireOverlay = false;
            }

            if (shouldFireOverlay) {
                lastRepeatedOverlayShownTime = now;
                isRepeatedTamperPending = false;
                performGlobalAction(GLOBAL_ACTION_HOME);
                overlayManager.showTamperProtectionOverlay(true, new Runnable() {
                    @Override
                    public void run() {
                        purgeRecentsAndReturnHome(null);
                    }
                });
                return;
            } else {
                isRepeatedTamperPending = false;
                lastRepeatedOverlayShownTime = now;
            }
        }

        if (isRecentsPurging) {
            return;
        }

        // === [توفير البطارية مع Device Owner] ===
        boolean isOwner = DeviceOwnerController.isDeviceOwner(this);

        // الأولوية القصوى: حماية الإعدادات (مع Device Owner نكتفي بحماية إمكانية الوصول فقط)
        if (isOwner && packageName != null && (packageName.equals("com.android.settings") || packageName.contains(".settings"))) {
            String _cls = event.getClassName() != null ? event.getClassName().toString().toLowerCase() : "";
            if (!_cls.contains("accessibility") && !_cls.contains("subsettings")) return;
        }
        if (handleUniversalProtection(event, packageName, isOwner)) {
            overlayManager.hideVisualBlurOverlay();
            return;
        }

        // مع Device Owner، النظام نفسه يقفل الـ Private DNS والوضع الآمن فنوقف مصائدهم لتوفير البطارية
        if (!isOwner && handlePrivateDnsTrap(event, packageName)) {
            overlayManager.hideVisualBlurOverlay();
            return;
        }

        if (!isOwner && handleSafeModeTrap(event, packageName)) {
            overlayManager.hideVisualBlurOverlay();
            return;
        }

        // مصيدة وضع توفير الطاقة الفائق (تتجاهل اقتراحات بحث الإعدادات)
        if (handleInfinixUltraPowerTrap(event, packageName)) {
            overlayManager.hideVisualBlurOverlay();
            return;
        }

        if (overlayManager.isFloatingWarningActive() || overlayManager.isVideoReminderShowing()) {
            return;
        }

        // ============================================================
        // تحديث الحزمة النشطة + فرض قفل التطبيقات
        // [تعديل 2-د] فرض قفل التطبيقات يعمل فقط على TYPE_WINDOW_STATE_CHANGED
        // لمنع الوميض في فيسبوك (الذي يرسل TYPE_WINDOW_CONTENT_CHANGED بسرعة)
        // ============================================================
        if (evType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && !packageName.equals("com.android.systemui")) {
            if (!packageName.equals(currentActivePackage)) {
                currentActivePackage = packageName;
                VisualGuardEngine.resetFrameSignature();
            }

            // [تعديل 2-هـ] مهلة 1.5 ثانية + قفل isBlockDialogVisible لمنع تكرار نافذة الحظر
            if (enforcePoliciesNow(packageName)) {
                long blockNow = System.currentTimeMillis();
                if (blockNow - lastBlockTimestamp < 1500) {
                    overlayManager.hideVisualBlurOverlay();
                    return;
                }
                lastBlockTimestamp = blockNow;
                isBlockDialogVisible = true;
                overlayManager.hideVisualBlurOverlay();
                return;
            }
        }

        if (ContentFilterEngine.isExcludedApp(packageName)) {
            return;
        }

        boolean isWindowSwitch = (evType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
        if (isWindowSwitch) {
            lastScanTime = 0;
            if (!packageName.equals(currentActivePackage)) {
                currentActivePackage = packageName;
                VisualGuardEngine.resetFrameSignature();
            }
        } else if (currentActivePackage.isEmpty()) {
            currentActivePackage = packageName;
        }

        // 1. التطبيقات المحظورة مباشرة
        if (ContentFilterEngine.isBlockedApp(packageName)) {
            if (EmergencyPassManager.isTemporarilyAllowed(this, packageName)) {
                return;
            }
            overlayManager.hideVisualBlurOverlay();
            triggerHardLock();
            return;
        }

        // 2. مصيدة ديالوج الحذف من اللانشر
        if (!DeviceOwnerController.isDeviceOwner(this) && handleLauncherUninstallDialog(event, packageName)) {
            overlayManager.hideVisualBlurOverlay();
            return;
        }

        // 3. تجاهل اللانشر وتطبيقنا + اعتراض الضغط المطول على أيقونة التطبيق
        if (!DeviceOwnerController.isDeviceOwner(this) && isLauncher(packageName)) {
            if (evType == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED) {
                String clickedText = "";
                if (event.getText() != null) {
                    for (CharSequence cs : event.getText()) {
                        if (cs != null) {
                            clickedText += cs.toString() + " ";
                        }
                    }
                }
                String desc = event.getContentDescription() != null
                        ? event.getContentDescription().toString()
                        : "";

                if (clickedText.contains(MY_APP_NAME) || desc.contains(MY_APP_NAME)) {
                    performGlobalAction(GLOBAL_ACTION_BACK);
                    return;
                }
            }
            return;
        }

        if (packageName.equals(getPackageName())) {
            return;
        }

        // 4. فحص الكتابة الفوري
        if (evType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            if (event.getText() != null && !event.getText().isEmpty()) {
                String typedText = event.getText().toString();
                if (DIAG_TOAST_ENABLED) {
                    explainCurrentMonitoring("TXT", packageName, currentActivePackage, typedText);
                }
                if (now - lastBlockTime >= 1200) {
                    String matched = ContentFilterEngine.findTypedViolation(typedText, packageName);
                    if (matched != null) {
                        lastBlockTime = now;
                        overlayManager.hideVisualBlurOverlay();
                        handleViolation(matched);
                        return;
                    }
                }
            }
        }

        // 5. فحص النصوص الظاهرة
        AccessibilityNodeInfo nodeInfo = getRootInActiveWindow();
        if (nodeInfo == null) return;

        try {
            String topPackage = nodeInfo.getPackageName() != null
                    ? nodeInfo.getPackageName().toString()
                    : "";

            if (INSTAPAY_PACKAGE.equals(topPackage)) {
                currentActivePackage = topPackage;
                return;
            }

            if (!topPackage.isEmpty()
                    && !ContentFilterEngine.isExcludedApp(topPackage)
                    && !isLauncher(topPackage)
                    && !topPackage.equals(getPackageName())) {
                currentActivePackage = topPackage;
                checkBlockedContent(nodeInfo, topPackage);
            }
        } finally {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                nodeInfo.recycle();
            }
        }
    }

    // ============================================================
    // تنفيذ أمر التعطيل عن بُعد لتمكين InstaPay
    // ============================================================

    @Override
    public void executeRemoteDisableForInstaPay(final String cmdId) {
        if (cmdId == null || cmdId.trim().isEmpty()) return;

        SharedPreferences prefs = getSharedPreferences("killer_control", MODE_PRIVATE);

        String alreadyExecuted = prefs.getString("last_disable_cmd_id", "");
        if (cmdId.equals(alreadyExecuted)) {
            return;
        }
        prefs.edit().putString("last_disable_cmd_id", cmdId).commit();

        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    Toast.makeText(getApplicationContext(),
                            "جاري تعطيل الخدمة للتمكين من استخدام InstaPay...",
                            Toast.LENGTH_LONG).show();
                } catch (Exception ignored) {
                }

                mainHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            if (overlayManager != null) {
                                overlayManager.hideAll();
                            }
                        } catch (Exception ignored) {
                        }

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                            try {
                                disableSelf();
                            } catch (Exception ignored) {
                            }
                        }
                    }
                }, 600);
            }
        });
    }

    // ============================================================
    // كاشف شاشة البحث في الإعدادات (لمنع الإنذارات الكاذبة من الاقتراحات)
    // ============================================================

    private boolean isSettingsSearchScreen(AccessibilityNodeInfo root, String pkg, String cls) {
        String p = pkg != null ? pkg.toLowerCase(Locale.ROOT) : "";
        String c = cls != null ? cls.toLowerCase(Locale.ROOT) : "";

        if (p.contains("settings.intelligence")
                || p.contains("searchbox")
                || c.contains("searchactivity")
                || c.contains("searchfragment")
                || c.contains("settingssearch")) {
            return true;
        }

        if (root != null) {
            return hasSettingsSearchInput(root, 0);
        }
        return false;
    }

    private boolean hasSettingsSearchInput(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 7) return false;

        String viewId = node.getViewIdResourceName();
        if (viewId != null) {
            String idLow = viewId.toLowerCase(Locale.ROOT);
            if (idLow.contains("search_src_text")
                    || idLow.contains("search_bar")
                    || idLow.contains("search_plate")
                    || idLow.contains("search_edit")
                    || idLow.contains("search_input")) {
                return true;
            }
        }

        CharSequence clsCs = node.getClassName();
        if (clsCs != null && clsCs.toString().toLowerCase(Locale.ROOT).contains("edittext")) {
            String hint = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.getHintText() != null)
                    ? node.getHintText().toString().toLowerCase(Locale.ROOT)
                    : "";
            String desc = node.getContentDescription() != null
                    ? node.getContentDescription().toString().toLowerCase(Locale.ROOT)
                    : "";
            String txt = node.getText() != null
                    ? node.getText().toString().toLowerCase(Locale.ROOT)
                    : "";
            String combined = hint + " " + desc + " " + txt;

            // استثناء صريح لخانة إدخال Private DNS حتى لا تُعتبر بحثاً
            if (combined.contains("dns") || combined.contains("مضيف") || combined.contains("hostname")) {
                return false;
            }
            if (combined.contains("بحث") || combined.contains("ابحث") || combined.contains("search")) {
                return true;
            }
        }

        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                boolean found = hasSettingsSearchInput(child, depth + 1);
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                    child.recycle();
                }
                if (found) return true;
            }
        }
        return false;
    }

    // ============================================================
    // Private DNS Dialog Trap (دقيق - لا يتأثر باقتراحات البحث)
    // ============================================================

    private boolean handlePrivateDnsTrap(AccessibilityEvent event, String pkg) {
        String p = pkg.toLowerCase(Locale.ROOT);
        if (!p.contains("settings") || p.contains("intelligence")) {
            return false;
        }

        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            return false;
        }

        long now = System.currentTimeMillis();
        if (now - lastPrivateDnsTrapTime < 450) {
            return false;
        }

        String cls = event.getClassName() != null ? event.getClassName().toString() : "";
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return false;
        }

        try {
            String rootPkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
            if (!rootPkg.toLowerCase(Locale.ROOT).contains("settings")) {
                return false;
            }

            if (isSettingsSearchScreen(root, pkg, cls)) {
                return false;
            }

            boolean isActualDnsDialog = findText(root, "يُرجى إدخال اسم مضيف DNS")
                    || findText(root, "اسم مضيف مزوّد \"نظام أسماء النطاقات الخاص\"")
                    || findText(root, "Private DNS provider hostname")
                    || ((findText(root, "نظام أسماء النطاقات الخاص") || findText(root, "Private DNS") || findText(root, "DNS privado"))
                    && (findText(root, "إيقاف") || findText(root, "تلقائي") || findText(root, "Automatic") || findText(root, "Off")));

            if (isActualDnsDialog) {
                lastPrivateDnsTrapTime = now;
                lastBlockTime = now;
                triggerInstantTamperLock();
                return true;
            }
        } finally {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                root.recycle();
            }
        }
        return false;
    }

    // ============================================================
    // Safe Mode Trap (systemui / android only - strict dialog match)
    // ============================================================

    private boolean isStrictSafeModePrompt(String s) {
        if (s == null) return false;
        String lower = s.toLowerCase(Locale.ROOT);
        return s.contains("إعادة تشغيل هاتفك في الوضع الآمن")
                || s.contains("إعادة تشغيل في الوضع الآمن")
                || s.contains("اعادة تشغيل في الوضع الامن")
                || lower.contains("reboot to safe mode")
                || lower.contains("restart in safe mode")
                || lower.contains("reiniciar en modo seguro");
    }

    private boolean handleSafeModeTrap(AccessibilityEvent event, String pkg) {
        if (!"com.android.systemui".equals(pkg) && !"android".equals(pkg)) {
            return false;
        }

        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            return false;
        }

        if (event.getText() != null) {
            for (CharSequence cs : event.getText()) {
                if (cs != null && isStrictSafeModePrompt(cs.toString())) {
                    killSafeModeDialog();
                    return true;
                }
            }
        }

        long now = System.currentTimeMillis();
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && (now - lastSafeModeCheckTime < 150)) {
            return false;
        }
        lastSafeModeCheckTime = now;

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;

        try {
            boolean isSafeModeScreen = findText(root, "إعادة تشغيل هاتفك في الوضع الآمن")
                    || findText(root, "إعادة تشغيل في الوضع الآمن")
                    || findText(root, "اعادة تشغيل في الوضع الامن")
                    || findText(root, "Reboot to safe mode")
                    || findText(root, "Restart in safe mode")
                    || findText(root, "Reiniciar en modo seguro");

            if (isSafeModeScreen) {
                killSafeModeDialog();
                return true;
            }
        } finally {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                root.recycle();
            }
        }
        return false;
    }

    private void killSafeModeDialog() {
        performGlobalAction(GLOBAL_ACTION_BACK);
        performGlobalAction(GLOBAL_ACTION_HOME);
        triggerInstantTamperLock();
    }

    // ============================================================
    // مصيدة وضع توفير الطاقة الفائق Infinix (لا تتأثر ببحث الإعدادات)
    // ============================================================

    private boolean isInfinixPowerPackage(String pkg) {
        String mfg = android.os.Build.MANUFACTURER != null ? android.os.Build.MANUFACTURER.toLowerCase() : "";
        if (!mfg.contains("infinix") && !mfg.contains("tecno") && !mfg.contains("itel") && !mfg.contains("transsion")) return false;
        if (pkg == null || pkg.isEmpty()) return false;
        String p = pkg.toLowerCase(Locale.ROOT);
        if (p.contains("intelligence")) return false;
        return p.startsWith("com.transsion.batterylab")
                || p.equals("com.transsion.powercenter")
                || p.equals("com.transsion.phonemaster")
                || p.contains("settings");
    }

    private boolean handleInfinixUltraPowerTrap(AccessibilityEvent event, String pkg) {
        if (!isInfinixPowerPackage(pkg)) {
            return false;
        }

        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            return false;
        }

        long now = System.currentTimeMillis();
        if (now - lastUltraPowerTrapTime < 450) {
            return false;
        }

        String cls = event.getClassName() != null ? event.getClassName().toString() : "";
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return false;
        }

        try {
            String rootPkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
            if (!isInfinixPowerPackage(rootPkg) || "com.android.systemui".equals(rootPkg)) {
                return false;
            }

            if (isSettingsSearchScreen(root, pkg, cls)) {
                return false;
            }

            if (findText(root, "توفير الطاقة الفائق")
                    || findText(root, "وضع توفير الطاقة الفائق")
                    || findText(root, "توفير طاقة فائق")
                    || findText(root, "وضع التوفير الفائق")
                    || findText(root, "ماراثون الطاقة")
                    || findText(root, "Ultra power saving")
                    || findText(root, "Ultra Power")
                    || findText(root, "Power Marathon")) {
                lastUltraPowerTrapTime = now;
                lastBlockTime = now;
                triggerInstantTamperLock();
                return true;
            }
        } finally {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                root.recycle();
            }
        }
        return false;
    }

    // ============================================================
    // Visual Protection (Full-Screen Blur + Stealth Recents Kill)
    // ============================================================

    private void triggerVisualBlurAndHomeExit(float aiRisk, Bitmap screenSnapshot) {
        if (isVisualExitPending) {
            if (screenSnapshot != null && !screenSnapshot.isRecycled()) {
                screenSnapshot.recycle();
            }
            return;
        }

        if (!tryAcquireGlobalBlockLock()) {
            if (screenSnapshot != null && !screenSnapshot.isRecycled()) {
                screenSnapshot.recycle();
            }
            return;
        }

        isVisualExitPending = true;
        lastBlockTime = System.currentTimeMillis();

        overlayManager.showRealBlurOverlay(aiRisk, screenSnapshot, DEBUG_MODE);

        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                overlayManager.playWarningSound();
                executeAdvancedKillAction(new Runnable() {
                    @Override
                    public void run() {
                        VisualGuardEngine.resetFrameSignature();
                        lastBlockTime = System.currentTimeMillis();
                        isVisualExitPending = false;
                    }
                });
            }
        }, 1500);
    }

    // ============================================================
    // System Anti-Tamper (Escalation on 2nd Attempt + Recents Purge)
    // ============================================================

    private void triggerTamperAlertFeedback() {
        long now = System.currentTimeMillis();
        if (now - lastTamperAlertTime < 1200) return;
        lastTamperAlertTime = now;

        try {
            Vibrator vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (vibrator != null && vibrator.hasVibrator()) {
                long[] pattern = {0, 180, 90, 220, 90, 300};
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    int[] amplitudes = {0, 255, 0, 255, 0, 255};
                    vibrator.vibrate(VibrationEffect.createWaveform(pattern, amplitudes, -1));
                } else {
                    vibrator.vibrate(pattern, -1);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void triggerInstantTamperLock() {
        long now = System.currentTimeMillis();

        if (overlayManager != null) {
            overlayManager.hideVideoReminderOverlayImmediate();
        }

        // تفعيل القفل الاستباقي لقائمة إمكانية الوصول لمنع الدخول إليها مرة أخرى
        accessibilityPreemptiveLockUntil = now + PREEMPTIVE_ACCESSIBILITY_LOCK_MS;

        if (firstTamperAttemptTime == 0 || (now - firstTamperAttemptTime) > TAMPER_WINDOW_MS) {
            tamperAttemptCount = 1;
            firstTamperAttemptTime = now;
        } else {
            tamperAttemptCount++;
        }

        // إلغاء أي Dialog تأكيد إيقاف فوراً قبل الخروج للرئيسية (يغلق ثغرة السرعة)
        performGlobalAction(GLOBAL_ACTION_BACK);
        performGlobalAction(GLOBAL_ACTION_BACK);
        performGlobalAction(GLOBAL_ACTION_HOME);
        triggerTamperAlertFeedback();

        // من المحاولة الثانية خلال 15 ثانية: قفل شاشة النظام بالكامل بعد مسح القائمة الحديثة
        if (tamperAttemptCount >= 2) {
            tamperAttemptCount = 0;
            firstTamperAttemptTime = 0;
            isRepeatedTamperPending = true;

            overlayManager.showTamperProtectionOverlay(true, new Runnable() {
                @Override
                public void run() {
                    purgeRecentsAndReturnHome(new Runnable() {
                        @Override
                        public void run() {
                            performGlobalAction(GLOBAL_ACTION_HOME);
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
                            }
                        }
                    });
                }
            });
        } else {
            overlayManager.showTamperProtectionOverlay(false, new Runnable() {
                @Override
                public void run() {
                    purgeRecentsAndReturnHome(null);
                }
            });
        }
    }

    private void purgeRecentsAndReturnHome(final Runnable onDone) {
        if (isRecentsPurging) {
            if (onDone != null) {
                mainHandler.postDelayed(onDone, 200);
            }
            return;
        }
        isRecentsPurging = true;

        performGlobalAction(GLOBAL_ACTION_HOME);

        final int maxAttempts = 6;
        final int[] attempt = {0};
        final boolean[] clearClicked = {false};

        final Runnable finishToHome = new Runnable() {
            @Override
            public void run() {
                performGlobalAction(GLOBAL_ACTION_HOME);
                isRecentsPurging = false;
                if (onDone != null) {
                    onDone.run();
                }
            }
        };

        final Runnable[] stepClearRef = new Runnable[1];
        stepClearRef[0] = new Runnable() {
            @Override
            public void run() {
                attempt[0]++;
                boolean foundClearBtn = clickClearAllAcrossWindows();

                if (foundClearBtn) {
                    clearClicked[0] = true;
                    mainHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (!clickClearAllAcrossWindows() || attempt[0] >= maxAttempts) {
                                finishToHome.run();
                            } else if (stepClearRef[0] != null) {
                                mainHandler.postDelayed(stepClearRef[0], 100);
                            }
                        }
                    }, 180);
                    return;
                }

                if (clearClicked[0] || attempt[0] >= maxAttempts) {
                    finishToHome.run();
                } else if (stepClearRef[0] != null) {
                    mainHandler.postDelayed(stepClearRef[0], 110);
                }
            }
        };

        mainHandler.postDelayed(stepClearRef[0], 220);
    }

    private boolean isSystemControlPackage(String pkg) {
        if (pkg == null) return false;
        String p = pkg.toLowerCase(Locale.ROOT);
        if (p.contains("settings.intelligence")) return false;
        return p.contains("settings")
                || p.contains("packageinstaller")
                || p.contains("accessibility")
                || p.contains("securitycenter")
                || p.contains("safecenter")
                || p.contains("safetycenter")
                || p.contains("securitypermission")
                || p.contains("privacy")
                || p.contains("appdetail")
                || p.contains("systemmanager")
                || p.contains("iqoo.secure")
                || p.contains("vivo.permission")
                || p.contains("permissioncontroller");
    }

    private boolean isAccessibilityOuterListScreen(AccessibilityNodeInfo root, String evText) {
        boolean hasOuterListHeader = evText.contains("التطبيقات المثبتة")
                || evText.contains("الخدمات المثبتة")
                || evText.contains("التطبيقات التي تم تنزيلها")
                || evText.contains("Installed apps")
                || evText.contains("Installed services")
                || evText.contains("Downloaded apps")
                || evText.contains("Downloaded services")
                || evText.contains("Aplicaciones instaladas")
                || evText.contains("Servicios instalados")
                || findText(root, "التطبيقات المثبتة")
                || findText(root, "الخدمات المثبتة")
                || findText(root, "التطبيقات التي تم تنزيلها")
                || findText(root, "Installed apps")
                || findText(root, "Installed services")
                || findText(root, "Downloaded apps")
                || findText(root, "Downloaded services")
                || findText(root, "Aplicaciones instaladas")
                || findText(root, "Servicios instalados");

        if (!hasOuterListHeader) return false;

        boolean hasInnerAppDetail = findText(root, "اختصار " + MY_APP_NAME)
                || findText(root, "استخدام " + MY_APP_NAME)
                || findText(root, "Use " + MY_APP_NAME)
                || findText(root, MY_APP_NAME + " shortcut")
                || findText(root, "Usar " + MY_APP_NAME);

        return !hasInnerAppDetail;
    }

    private boolean isAccessibilitySectionScreen(AccessibilityNodeInfo root, String evText) {
        return isAccessibilityOuterListScreen(root, evText)
                || evText.contains("إمكانية الوصول")
                || evText.contains("امكانية الوصول")
                || evText.contains("Accessibility")
                || findText(root, "التطبيقات المثبتة")
                || findText(root, "التطبيقات التي تم تنزيلها")
                || findText(root, "Downloaded apps");
    }

    private boolean handleUniversalProtection(AccessibilityEvent event, String pkg, boolean isOwner) {
        if (!isSystemControlPackage(pkg)) return false;

        String cls = event.getClassName() != null ? event.getClassName().toString() : "";
        boolean isInstaller = pkg.toLowerCase(Locale.ROOT).contains("packageinstaller");

        if (isOwner && isInstaller) return false;

        StringBuilder evSb = new StringBuilder();
        if (event.getText() != null) {
            for (CharSequence cs : event.getText()) {
                if (cs != null) evSb.append(cs).append(" ");
            }
        }
        String evText = evSb.toString();

        if (!isOwner && event.getEventType() == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            String clickText = evText;
            if (event.getContentDescription() != null) {
                clickText += " " + event.getContentDescription().toString();
            }
            String clickLower = clickText.toLowerCase(Locale.ROOT);

            boolean clickedMyApp = clickText.contains(MY_APP_NAME);
            boolean clickedPrivacyRevoke = clickLower.contains("review app with full device access")
                    || clickLower.contains("remove access")
                    || clickLower.contains("view apps with full access")
                    || clickText.contains("إزالة إذن الوصول")
                    || clickText.contains("مراجعة التطبيق الذي يمتلك")
                    || clickText.contains("صلاحية الوصول الكامل");

            if (clickedMyApp || clickedPrivacyRevoke) {
                lastBlockTime = System.currentTimeMillis();
                triggerInstantTamperLock();
                return true;
            }
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;

        try {
            String rootPkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
            if (!isSystemControlPackage(rootPkg)) {
                return false;
            }

            // === [Device Owner Strict Mode: راقب صفحة Accessibility لتطبيقنا فقط وتجاهل DNS وباقي الإعدادات] ===
            if (isOwner) {
                boolean isNonA11ySettings = findText(root, "Private DNS") || findText(root, "DNS")
                        || findText(root, "نظام أسماء النطاقات") || findText(root, "Force stop")
                        || findText(root, "إيقاف إجباري") || findText(root, "App info")
                        || findText(root, "معلومات التطبيق") || findText(root, "Battery")
                        || findText(root, "البطارية") || findText(root, "Storage")
                        || findText(root, "التخزين");
                if (isNonA11ySettings) return false;

                boolean isA11yPage = findText(root, "Accessibility") || findText(root, "إمكانية الوصول")
                        || findText(root, "Installed apps") || findText(root, "التطبيقات المثبتة")
                        || findText(root, "Shortcut") || findText(root, "اختصار");
                boolean hasOurApp = evText.contains(MY_APP_NAME) || findText(root, MY_APP_NAME);
                if (isA11yPage && hasOurApp) {
                    lastBlockTime = System.currentTimeMillis();
                    try { performGlobalAction(GLOBAL_ACTION_BACK); } catch (Throwable ignored) {}
                    try { performGlobalAction(GLOBAL_ACTION_HOME); } catch (Throwable ignored) {}
                    triggerInstantTamperLock();
                    return true;
                }
                return false;
            }

            if (!isInstaller && isSettingsSearchScreen(root, pkg, cls)) {
                return false;
            }

            long now = System.currentTimeMillis();

            if (!isInstaller && now < accessibilityPreemptiveLockUntil && isAccessibilitySectionScreen(root, evText)) {
                lastBlockTime = now;
                triggerInstantTamperLock();
                return true;
            }

            boolean isPrivacyRevokeCard = (findText(root, "Review app with full device access")
                    || findText(root, "Remove access")
                    || findText(root, "إزالة إذن الوصول")
                    || findText(root, "مراجعة التطبيق"))
                    && (evText.contains(MY_APP_NAME) || findText(root, MY_APP_NAME));

            if (isPrivacyRevokeCard) {
                lastBlockTime = now;
                triggerInstantTamperLock();
                return true;
            }

            if (!isOwner) {
                boolean isResetPage = (findText(root, "إعادة ضبط بيانات المصنع")
                        || findText(root, "مسح جميع البيانات")
                        || findText(root, "إعادة ضبط كل الإعدادات")
                        || findText(root, "Factory data reset")
                        || findText(root, "Restablecer datos de fábrica"))
                        && (findText(root, "سيتم مسح")
                        || findText(root, "سيؤدي هذا الإجراء")
                        || findText(root, "إعادة الضبط")
                        || findText(root, "Erase all data")
                        || findText(root, "Se borrarán"));

                if (!DeviceOwnerController.isDeviceOwner(this) && isResetPage) {
                    lastBlockTime = now;
                    triggerInstantTamperLock();
                    return true;
                }
            }

            boolean hasMyApp = evText.contains(MY_APP_NAME) || findText(root, MY_APP_NAME);
            if (hasMyApp) {
                if (DeviceOwnerController.isDeviceOwner(this) && isInstaller) return false;
                if (isInstaller) {
                    boolean hasUninstallWord = findText(root, "إلغاء التثبيت")
                            || findText(root, "الغاء التثبيت")
                            || findText(root, "Uninstall")
                            || findText(root, "uninstall")
                            || findText(root, "إزالة")
                            || findText(root, "Desinstalar")
                            || findText(root, "Desactivar")
                            || cls.toLowerCase(Locale.ROOT).contains("uninstall");

                    boolean hasUpdateOrInstallWord = findText(root, "تحديث")
                            || findText(root, "تثبيت")
                            || findText(root, "Update")
                            || findText(root, "Install")
                            || findText(root, "Actualizar")
                            || findText(root, "Instalar");

                    if (hasUpdateOrInstallWord && !hasUninstallWord) {
                        return false;
                    }
                }

                if (!isInstaller && now >= accessibilityPreemptiveLockUntil && isAccessibilityOuterListScreen(root, evText)) {
                    return false;
                }

                lastBlockTime = now;
                triggerInstantTamperLock();
                return true;
            }
        } finally {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                root.recycle();
            }
        }
        return false;
    }

    // ============================================================
    // Launcher Uninstall Dialog
    // ============================================================

    private boolean handleLauncherUninstallDialog(AccessibilityEvent event, String pkg) {
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return false;
        if (!isLauncher(pkg)) return false;

        String cls = event.getClassName() != null ? event.getClassName().toString().toLowerCase(Locale.ROOT) : "";
        boolean isDialog = cls.contains("dialog")
                || cls.contains("alert")
                || cls.contains("popup")
                || cls.contains("uninstall")
                || cls.contains("sheet")
                || cls.contains("framelayout");

        if (!isDialog) return false;

        StringBuilder eventText = new StringBuilder();
        if (event.getText() != null) {
            for (CharSequence cs : event.getText()) {
                if (cs != null) eventText.append(cs).append(" ");
            }
        }
        String textStr = eventText.toString();

        AccessibilityNodeInfo root = getRootInActiveWindow();
        try {
            boolean hasMyApp = textStr.contains(MY_APP_NAME)
                    || (root != null && findText(root, MY_APP_NAME));
            if (!hasMyApp) return false;

            String[] uninstallWords = {
                    "إلغاء التثبيت", "الغاء التثبيت", "إزالة", "حذف",
                    "Uninstall", "uninstall", "Remove", "Delete",
                    "Desinstalar", "Eliminar"
            };

            for (String w : uninstallWords) {
                if (textStr.contains(w) || (root != null && findText(root, w))) {
                    lastBlockTime = System.currentTimeMillis();
                    triggerInstantTamperLock();
                    return true;
                }
            }
        } finally {
            if (root != null && Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                root.recycle();
            }
        }
        return false;
    }

    // ============================================================
    // Text Blocking & Violation Flow
    // ============================================================

    private void checkBlockedContent(AccessibilityNodeInfo nodeInfo, String topPackage) {
        long now = System.currentTimeMillis();
        if (now - lastScanTime < 350 || now - lastBlockTime < 1200) return;

        long nowScan = SystemClock.elapsedRealtime();
        if (nowScan - lastTextScanElapsed < TEXT_SCAN_THROTTLE_MS) return;
        lastTextScanElapsed = nowScan;

        lastScanTime = now;

        String rawText = extractText(nodeInfo);
        if (DIAG_TOAST_ENABLED) {
            explainCurrentMonitoring("SCR", currentActivePackage, topPackage, rawText);
        }

        String matched = ContentFilterEngine.findScreenViolation(rawText, topPackage);
        if (matched != null) {
            lastBlockTime = now;
            overlayManager.hideVisualBlurOverlay();
            handleViolation(matched);
        }
    }

    private String extractText(AccessibilityNodeInfo node) {
        if (node == null) return "";
        StringBuilder sb = new StringBuilder();
        CharSequence text = node.getText();
        if (text != null) sb.append(text).append(" ");
        CharSequence desc = node.getContentDescription();
        if (desc != null) sb.append(desc).append(" ");
        for (int i = 0; i < node.getChildCount(); i++) {
            sb.append(extractText(node.getChild(i)));
        }
        return sb.toString();
    }

    private void triggerHardLock() {
        overlayManager.playWarningSound();
        performGlobalAction(GLOBAL_ACTION_HOME);

        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
                }
                Toast.makeText(getApplicationContext(),
                        "⚠️ تم تقييد الوصول لحماية النظام",
                        Toast.LENGTH_SHORT).show();
            }
        }, 80);
    }

    private String buildViolationToastMessage(String matchedWord) {
        String cleanWord = (matchedWord != null) ? matchedWord.trim() : "";
        if (!cleanWord.isEmpty()) {
            return "تم رصد محتوي ضار \" " + cleanWord + " \" إِنَّ اللَّهَ كَانَ عَلَيْكُمْ رَقِيبًا ....... ⚠️";
        }
        return "تم رصد محتوي ضار إِنَّ اللَّهَ كَانَ عَلَيْكُمْ رَقِيبًا ....... ⚠️";
    }

    // ============================================================
    // Recent Apps Cleanup (IDs + Texts across all windows)
    // ============================================================

    private void handleViolation(final String matchedWord) {
        if (!tryAcquireGlobalBlockLock()) {
            return;
        }

        if (overlayManager != null && (overlayManager.isFloatingWarningActive()
                || overlayManager.isDeviceLockShowing()
                || overlayManager.isVideoReminderShowing())) {
            return;
        }

        blockCounter++;
        showWarningNotification(blockCounter);

        if (overlayManager != null) {
            overlayManager.playWarningSound();
        }

        final String toastMsg = buildViolationToastMessage(matchedWord);

        if (blockCounter >= 3) {
            blockCounter = 0;
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(getApplicationContext(),
                            toastMsg, Toast.LENGTH_LONG).show();
                }
            });

            if (overlayManager != null) {
                overlayManager.showFloatingWarning(DEBUG_MODE, new Runnable() {
                    @Override
                    public void run() {
                        performGlobalAction(GLOBAL_ACTION_HOME);
                        mainHandler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                purgeRecentsAndReturnHome(null);
                            }
                        }, 250);
                    }
                });
            } else {
                performGlobalAction(GLOBAL_ACTION_HOME);
            }
            return;
        }

        if (overlayManager != null) {
            overlayManager.showChevronCascadeAndGoHome(toastMsg, null);
        } else {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(getApplicationContext(),
                            toastMsg, Toast.LENGTH_LONG).show();
                }
            });
            performGlobalAction(GLOBAL_ACTION_HOME);
        }
    }

    private void executeAdvancedKillAction() {
        executeAdvancedKillAction(null);
    }

    private void executeAdvancedKillAction(final Runnable onFinished) {
        try { performGlobalAction(GLOBAL_ACTION_HOME); } catch (Throwable ignored) {}
        if (onFinished != null) {
            mainHandler.post(onFinished);
        }
    }

    private boolean clickClearAllAcrossWindows() {
        AccessibilityNodeInfo activeRoot = getRootInActiveWindow();
        if (clickClearAll(activeRoot)) {
            return true;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                List<AccessibilityWindowInfo> windows = getWindows();
                if (windows != null) {
                    for (AccessibilityWindowInfo win : windows) {
                        AccessibilityNodeInfo winRoot = win.getRoot();
                        if (winRoot != null) {
                            boolean hit = clickClearAll(winRoot);
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                                winRoot.recycle();
                            }
                            if (hit) return true;
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    private boolean clickClearAll(AccessibilityNodeInfo node) {
        if (node == null) return false;

        String viewId = node.getViewIdResourceName();
        if (viewId != null) {
            String idLow = viewId.toLowerCase(Locale.ROOT);
            if (idLow.contains("clear_all")
                    || idLow.contains("clearanimview")
                    || idLow.contains("btn_clear")
                    || idLow.contains("close_all")) {
                return clickSelfOrParent(node);
            }
        }

        String[] keywords = {
                "إغلاق الكل", "اغلاق الكل", "مسح الكل", "محو الكل", "إزالة الكل",
                "clear all", "close all", "تنظيف الكل"
        };

        String text = node.getText() != null ? node.getText().toString().toLowerCase(Locale.ROOT) : "";
        String contentDesc = node.getContentDescription() != null
                ? node.getContentDescription().toString().toLowerCase(Locale.ROOT)
                : "";

        for (String key : keywords) {
            if (text.contains(key) || contentDesc.contains(key)) {
                return clickSelfOrParent(node);
            }
        }

        for (int i = 0; i < node.getChildCount(); i++) {
            if (clickClearAll(node.getChild(i))) return true;
        }
        return false;
    }

    private boolean clickSelfOrParent(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo curr = node;
        while (curr != null) {
            if (curr.isClickable()) {
                return curr.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            }
            curr = curr.getParent();
        }
        return false;
    }

    private void clickAtCoordinates(float x, float y) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            GestureDescription.Builder builder = new GestureDescription.Builder();
            Path path = new Path();
            path.moveTo(x, y);
            builder.addStroke(new GestureDescription.StrokeDescription(path, 0, 100));
            dispatchGesture(builder.build(), null, null);
        }
    }

    // ============================================================
    // Accessibility Helpers
    // ============================================================

    private boolean findText(AccessibilityNodeInfo node, String word) {
        if (node == null || word == null) return false;
        List<AccessibilityNodeInfo> nodes = node.findAccessibilityNodeInfosByText(word);
        if (nodes != null && !nodes.isEmpty()) {
            for (AccessibilityNodeInfo n : nodes) {
                n.recycle();
            }
            return true;
        }
        return false;
    }

    private boolean isLauncher(String packageName) {
        if (packageName == null || packageName.isEmpty()) return false;
        String p = packageName.toLowerCase(Locale.ROOT);
        return packageName.equals(getDefaultLauncher())
                || p.contains("launcher")
                || p.contains("miui.home")
                || p.contains("poco")
                || p.contains("bbk.launcher")
                || p.contains("oppo.launcher")
                || p.contains("oplus.launcher")
                || p.contains("huawei.android.launcher")
                || p.contains("hihonor")
                || p.contains("transsion.hilauncher")
                || p.contains("transsion.xoslauncher")
                || p.contains("trebuchet")
                || p.contains("systemui");
    }

    private String getDefaultLauncher() {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_HOME);
        android.content.pm.ResolveInfo resolveInfo = getPackageManager()
                .resolveActivity(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
        return (resolveInfo != null && resolveInfo.activityInfo != null)
                ? resolveInfo.activityInfo.packageName
                : "";
    }

    // ============================================================
    // Notifications
    // ============================================================

    private void startForegroundServiceWithNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(new NotificationChannel(
                        CHANNEL_ID, "System Guard", NotificationManager.IMPORTANCE_LOW));
            }
            Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(this, CHANNEL_ID)
                    : new Notification.Builder(this);

            Notification notification = builder
                    .setContentTitle("Protection Active")
                    .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                    .setOngoing(true)
                    .build();

            startForeground(101, notification);
        } catch (Exception ignored) {
        }
    }

    private void showWarningNotification(int attempt) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(new NotificationChannel(
                        WARNING_CHANNEL_ID, "Alerts", NotificationManager.IMPORTANCE_HIGH));
            }
            Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(this, WARNING_CHANNEL_ID)
                    : new Notification.Builder(this);

            Notification notification = builder
                    .setContentTitle("TheSalafikiller " + attempt)
                    .setContentText("إن الذين يخشون ربهم بالغيب لهم مغفرة وأجر كبير")
                    .setSmallIcon(android.R.drawable.stat_sys_warning)
                    .build();

            nm.notify(attempt + 1000, notification);
        } catch (Exception ignored) {
        }
    }

    // ============================================================
    // Lifecycle
    // ============================================================

    @Override
    public void onInterrupt() {
        mainHandler.removeCallbacks(visualHeartbeatRunnable);
        mainHandler.removeCallbacks(policyHeartbeatRunnable);
        SheikhPolicyManager.setListener(null);
        RemoteControlManager.stopRealtimeCommandStream();
        if (overlayManager != null) overlayManager.hideAll();
        isVisualExitPending = false;
        isRecentsPurging = false;
        isBlockDialogVisible = false;
        RemoteControlManager.unregisterActiveService(this);
    }

    @Override
    public void onDestroy() {
        mainHandler.removeCallbacks(visualHeartbeatRunnable);
        mainHandler.removeCallbacks(policyHeartbeatRunnable);
        SheikhPolicyManager.setListener(null);
        RemoteControlManager.stopRealtimeCommandStream();
        if (overlayManager != null) overlayManager.hideAll();
        isVisualExitPending = false;
        isRecentsPurging = false;
        isBlockDialogVisible = false;
        RemoteControlManager.unregisterActiveService(this);
        super.onDestroy();
    }
    public void resetBlockDialogFlag() {
    isBlockDialogVisible = false;
}

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        final android.content.Context appCtx = getApplicationContext();
        DeviceOwnerController.forceEnableAccessibility(appCtx);
        mainHandler.postDelayed(new Runnable() {
            @Override public void run() { DeviceOwnerController.forceEnableAccessibility(appCtx); }
        }, 600L);
        mainHandler.postDelayed(new Runnable() {
            @Override public void run() { DeviceOwnerController.forceEnableAccessibility(appCtx); }
        }, 1800L);
        return super.onUnbind(intent);
    }
}
