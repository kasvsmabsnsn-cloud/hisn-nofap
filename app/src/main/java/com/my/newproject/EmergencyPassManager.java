package com.my.newproject;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class EmergencyPassManager {

    private static final String PREFS = "killer_control";
    private static final String KEY_DAY = "emg_pass_day";
    private static final String KEY_USED_COUNT = "emg_pass_used";

    public static final int MAX_DAILY_PASSES = 2;
    public static final long PASS_DURATION_MS = 3 * 60 * 1000L; // 3 دقائق

    private static volatile String activeUnlockedPkg = null;
    private static volatile long activeUnlockUntilElapsed = 0L;

    private EmergencyPassManager() {}

    private static String todayKey() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    public static synchronized int getRemainingPassesToday(Context ctx) {
        SharedPreferences prefs = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String today = todayKey();
        if (!today.equals(prefs.getString(KEY_DAY, ""))) {
            prefs.edit().putString(KEY_DAY, today).putInt(KEY_USED_COUNT, 0).commit();
            return MAX_DAILY_PASSES;
        }
        int used = prefs.getInt(KEY_USED_COUNT, 0);
        return Math.max(0, MAX_DAILY_PASSES - used);
    }

    /** تفعيل فتح طارئ للتطبيق لمدة 3 دقائق (يرجع true لو نجح) */
    public static synchronized boolean grantEmergencyPass(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return false;
        int remaining = getRemainingPassesToday(ctx);
        if (remaining <= 0) return false;

        SharedPreferences prefs = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int used = prefs.getInt(KEY_USED_COUNT, 0);
        prefs.edit().putInt(KEY_USED_COUNT, used + 1).commit();

        activeUnlockedPkg = pkg;
        activeUnlockUntilElapsed = SystemClock.elapsedRealtime() + PASS_DURATION_MS;
        return true;
    }

    /** هل التطبيق ده معاه تذكرة طوارئ شغالة دلوقتي؟ */
    public static boolean isTemporarilyUnlocked(String pkg) {
        if (pkg == null || !pkg.equals(activeUnlockedPkg)) return false;
        if (SystemClock.elapsedRealtime() < activeUnlockUntilElapsed) {
            return true;
        }
        // انتهت الـ 3 دقائق -> تصفير فوري
        activeUnlockedPkg = null;
        activeUnlockUntilElapsed = 0L;
        return false;
        
    }
        public static boolean isTemporarilyAllowed(Context ctx, String pkg) {
        return isTemporarilyUnlocked(pkg);
    }

}

