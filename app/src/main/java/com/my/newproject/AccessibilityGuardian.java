package com.my.newproject;

import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import java.util.List;

public class AccessibilityGuardian {

    private static final String INSTAPAY_PKG = "com.egyptianbanks.instapay";

    private static final String[] EGYPT_FINANCIAL_PKGS = {
        "com.egyptianbanks.instapay",
        "com.nbe.alahlynet", "com.alahly.nbe", "com.banquemisr.bmonline",
        "com.cibeg.mobile", "com.qnb.alahli", "com.alexbank.mobile",
        "com.vodafone.anavodafone", "com.orange.myorange.egypt",
        "com.te.mywe", "com.etisalat.myetisalat",
        "com.fawry.myfawry", "com.telda.app"
    };

    public static boolean isFinancialApp(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        String p = pkg.toLowerCase(java.util.Locale.ROOT);
        for (String fp : EGYPT_FINANCIAL_PKGS) {
            if (p.equals(fp)) return true;
        }
        return p.contains("instapay") || p.contains("bank") || p.contains("wallet")
                || p.contains("fawry") || p.contains("telda") || p.contains("valu");
    }

    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static boolean isInstaPayWatchActive = false;
    public static boolean isInstaPayWatchActive() { return isInstaPayWatchActive; }

    public static String getServiceComponentName(Context ctx) {
        return ctx.getPackageName() + "/" + MyAccessibilityService.class.getName();
    }

    /**
     * تفعيل أو تعطيل خدمة إمكانية الوصول صامتاً (يتطلب صلاحية WRITE_SECURE_SETTINGS)
     */
    public static boolean setAccessibilityEnabled(Context ctx, boolean enable) {
        try {
            String target = getServiceComponentName(ctx);
            String current = Settings.Secure.getString(
                    ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            );
            if (current == null) current = "";

            String updated;
            if (enable) {
                if (current.contains(target)) {
                    updated = current;
                } else {
                    updated = current.isEmpty() ? target : (current + ":" + target);
                }
            } else {
                updated = current.replace(target, "")
                        .replace("::", ":")
                        .replaceAll("^:|:$", "");
            }

            Settings.Secure.putString(
                    ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    updated
            );
            Settings.Secure.putInt(
                    ctx.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED,
                    enable ? 1 : (updated.isEmpty() ? 0 : 1)
            );
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * وضع إنستا باي الذكي: يطفي الخدمة -> يفتح إنستا باي -> يراقب خروجه -> يرجّع الخدمة فوراً
     */
    public static void launchInstaPaySafely(final Context ctx) {
        final Context appCtx = ctx.getApplicationContext();

        if (!setAccessibilityEnabled(appCtx, false)) {
            Toast.makeText(appCtx, "يتطلب تفعيل Device Owner أولاً", Toast.LENGTH_SHORT).show();
            return;
        }

        Intent launchIntent = appCtx.getPackageManager().getLaunchIntentForPackage(INSTAPAY_PKG);
        if (launchIntent == null) {
            setAccessibilityEnabled(appCtx, true);
            Toast.makeText(appCtx, "تطبيق InstaPay غير مثبت على الجهاز", Toast.LENGTH_SHORT).show();
            return;
        }

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        appCtx.startActivity(launchIntent);

        if (isInstaPayWatchActive) return;
        isInstaPayWatchActive = true;

        final int[] outsideTicks = {0};
        final Runnable watcher = new Runnable() {
            @Override
            public void run() {
                String topPkg = getForegroundPackage(appCtx);
                if (INSTAPAY_PKG.equals(topPkg)) {
                    outsideTicks[0] = 0;
                    handler.postDelayed(this, 2000L);
                } else {
                    outsideTicks[0]++;
                    // ننتظر 4 ثواني (2 ticks) بعد الخروج للتأكد إنه قفل إنستا باي فعلاً
                    if (outsideTicks[0] >= 2) {
                        setAccessibilityEnabled(appCtx, true);
                        isInstaPayWatchActive = false;
                    } else {
                        handler.postDelayed(this, 2000L);
                    }
                }
            }
        };
        // مهلة 5 ثواني في البداية حتى يفتح إنستا باي بالكامل
        handler.postDelayed(watcher, 5000L);
    }

    private static String getForegroundPackage(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return "";
        try {
            UsageStatsManager usm = (UsageStatsManager) ctx.getSystemService(Context.USAGE_STATS_SERVICE);
            long now = System.currentTimeMillis();
            List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 15000L, now);
            if (stats == null || stats.isEmpty()) return "";
            UsageStats recent = null;
            for (UsageStats u : stats) {
                if (recent == null || u.getLastTimeUsed() > recent.getLastTimeUsed()) {
                    recent = u;
                }
            }
            return recent != null ? recent.getPackageName() : "";
        } catch (Exception e) {
            return "";
        }
    }
}
