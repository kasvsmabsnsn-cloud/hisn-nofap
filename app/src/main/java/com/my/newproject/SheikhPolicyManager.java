package com.my.newproject;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.Calendar;
import java.util.Locale;

public class SheikhPolicyManager {

    private static final String PREFS_NAME = "sheikh_policy_store";
    private static final String KEY_LOCK_UNTIL_WALL = "lock_until_wall";
    private static final String KEY_LOCK_UNTIL_ELAPSED = "lock_until_elapsed";
    private static final String KEY_LOCK_MSG = "lock_msg";
    private static final String KEY_GLOBAL_LIMIT_MIN = "global_limit_min";
    private static final String KEY_GLOBAL_CYCLE_HOURS = "global_cycle_hours";
    private static final String KEY_RESET_TOKEN = "reset_token";
    private static final String KEY_APPS_JSON = "apps_rules_json";

    // قفل تعديل الإعدادات الذاتي (أقل مدة: سنة كاملة = 365 يوم)
    private static final String KEY_SELF_LOCK_UNTIL_WALL = "self_lock_until_wall";
    private static final String KEY_SELF_LOCK_UNTIL_ELAPSED = "self_lock_until_elapsed";
    public static final long MIN_SELF_LOCK_MS = 365L * 24L * 3600000L;

    private static final String KEY_GLOBAL_USED_MS = "global_used_ms";
    private static final String KEY_GLOBAL_CYCLE_WALL = "global_cycle_start_wall";
    private static final String KEY_GLOBAL_CYCLE_ELAPSED = "global_cycle_start_elapsed";
    private static final String KEY_GLOBAL_REPORTED_UNLOCK = "global_reported_unlock";

    private static final String PREFIX_APP_USED_MS = "app_used_ms_";
    private static final String PREFIX_APP_CYCLE_WALL = "app_cycle_wall_";
    private static final String PREFIX_APP_CYCLE_ELAPSED = "app_cycle_elapsed_";
    private static final String PREFIX_APP_REPORTED_UNLOCK = "app_reported_unlock_";

    public interface PolicyChangeListener {
        void onPolicyUpdated();
    }

    private static volatile PolicyChangeListener listener = null;

    public static void setListener(PolicyChangeListener l) {
        listener = l;
    }

    public static String encodePkg(String pkg) {
        if (pkg == null) return "";
        return pkg.replace(".", "_DOT_");
    }

    // ============================================================
    // 1. وضع الانضباط الذاتي (القفل العام + القفل الفردي لكل تطبيق)
    // ============================================================

    public static long getRemainingSelfLockMs(Context ctx) {
        if (ctx == null) return 0L;
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        long wallDeadline = prefs.getLong(KEY_SELF_LOCK_UNTIL_WALL, 0L);
        long elapsedDeadline = prefs.getLong(KEY_SELF_LOCK_UNTIL_ELAPSED, 0L);
        if (wallDeadline <= 0L) return 0L;

        long remElapsed = elapsedDeadline - SystemClock.elapsedRealtime();
        long remWall = wallDeadline - System.currentTimeMillis();

        if (elapsedDeadline > 0L && remElapsed > 0L) {
            return remElapsed;
        }
        return remWall > 0L ? remWall : 0L;
    }

    public static boolean isSelfSettingsLocked(Context ctx) {
        return getRemainingSelfLockMs(ctx) > 0L;
    }

    public static void activateSelfCommitmentLock(Context ctx, long requestedDurationMs) {
        if (ctx == null) return;
        long duration = Math.max(requestedDurationMs, MIN_SELF_LOCK_MS);
        long wallDeadline = System.currentTimeMillis() + duration;
        long elapsedDeadline = SystemClock.elapsedRealtime() + duration;

        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
                .putLong(KEY_SELF_LOCK_UNTIL_WALL, wallDeadline)
                .putLong(KEY_SELF_LOCK_UNTIL_ELAPSED, elapsedDeadline)
                .commit();

        showPolicyToast(ctx, "تم قفل إعدادات الوقت لمدة سنة بنجاح. لأي تعديل لاحق تواصل مع الدعم.");
        if (listener != null) listener.onPolicyUpdated();
    }

    public static boolean saveSelfGlobalLimit(Context ctx, int limitMinutes, int cycleHours) {
        if (ctx == null || isSelfSettingsLocked(ctx)) {
            showPolicyToast(ctx, "الإعدادات مقفولة حالياً، تواصل مع الدعم لتعديل الوقت");
            return false;
        }
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
                .putInt(KEY_GLOBAL_LIMIT_MIN, Math.max(0, limitMinutes))
                .putInt(KEY_GLOBAL_CYCLE_HOURS, Math.max(1, cycleHours))
                .commit();
        if (listener != null) listener.onPolicyUpdated();
        return true;
    }

    public static boolean saveSelfAppRule(Context ctx, String pkg, boolean blocked, int limitMinutes, int cycleHours) {
        DeviceOwnerController.setAppSuspended(ctx, pkg, blocked);
        if (ctx == null || pkg == null || pkg.isEmpty()) return false;
        if (isSelfSettingsLocked(ctx) || isAppLockedLocally(ctx, pkg)) {
            showPolicyToast(ctx, "هذا التطبيق مقفول حالياً، تواصل مع الدعم لتعديل الوقت");
            return false;
        }
        try {
            SharedPreferences prefs = ctx.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            JSONObject appsObj = getAppsJsonObject(prefs);
            String enc = encodePkg(pkg);

            if (!blocked && limitMinutes <= 0) {
                appsObj.remove(enc);
            } else {
                JSONObject rule = new JSONObject();
                rule.put("blocked", blocked);
                rule.put("exempt", false);
                rule.put("limit_minutes", Math.max(0, limitMinutes));
                rule.put("cycle_hours", Math.max(1, cycleHours));
                appsObj.put(enc, rule);
            }
            prefs.edit().putString(KEY_APPS_JSON, appsObj.toString()).commit();
            if (listener != null) listener.onPolicyUpdated();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    /** تعديل أو فك حظر تطبيق بصلاحية الأدمن (يتخطى القفل المحلي لمدة سنة) */
    public static boolean adminOverrideAppRule(Context ctx, String pkg, boolean blocked, int limitMinutes, int cycleHours) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return false;
        DeviceOwnerController.setAppSuspended(ctx, pkg, blocked);
        try {
            SharedPreferences prefs = ctx.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            JSONObject appsObj = getAppsJsonObject(prefs);
            String enc = encodePkg(pkg);

            if (!blocked && limitMinutes <= 0) {
                appsObj.remove(enc);
            } else {
                JSONObject rule = new JSONObject();
                rule.put("blocked", blocked);
                rule.put("exempt", false);
                rule.put("limit_minutes", Math.max(0, limitMinutes));
                rule.put("cycle_hours", Math.max(1, cycleHours));
                appsObj.put(enc, rule);
            }
            prefs.edit().putString(KEY_APPS_JSON, appsObj.toString()).commit();
            if (listener != null) listener.onPolicyUpdated();
            notifyAppLimitSet(ctx, pkg, blocked, limitMinutes);
        return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    /** مسح جميع قواعد حظر التطبيقات المحلية بصلاحية الأدمن */
    public static void adminClearAllAppRules(Context ctx) {
        if (ctx == null) return;
        try {
            SharedPreferences prefs = ctx.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit().putString(KEY_APPS_JSON, "{}").commit();
            if (listener != null) listener.onPolicyUpdated();
        } catch (Exception ignored) {}
    }

    /** هل التطبيق ده مقفول محلياً (ممنوع تعديله أو فكه إلا من الدعم)؟ */
    public static boolean isAppLockedLocally(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return false;
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        JSONObject rule = getAppsJsonObject(prefs).optJSONObject(encodePkg(pkg));
        if (rule == null) return false;
        long lockedUntil = rule.optLong("locked_until_wall", 0L);
        return lockedUntil > System.currentTimeMillis();
    }

    /** حفظ وقفل تطبيق واحد (المقفول لا يتعدل، وغير المقفول يُقفل في أي وقت) */
    public static boolean saveAndLockSingleApp(Context ctx, String pkg,
                                               boolean blocked,
                                               int limitMinutes, int cycleHours,
                                               int startHour24, int startMin,
                                               int endHour24, int endMin,
                                               boolean useTimeWindow,
                                               boolean lockForYear) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return false;

        if (isAppLockedLocally(ctx, pkg)) {
            showPolicyToast(ctx, "هذا التطبيق مقفول بالفعل، للتعديل تواصل مع الدعم");
            return false;
        }

        try {
            SharedPreferences prefs = ctx.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            JSONObject appsObj = getAppsJsonObject(prefs);
            String enc = encodePkg(pkg);

            JSONObject rule = new JSONObject();
            rule.put("blocked", blocked);
            rule.put("exempt", false);
            rule.put("limit_minutes", Math.max(0, limitMinutes));
            rule.put("cycle_hours", Math.max(1, cycleHours));

            if (useTimeWindow) {
                rule.put("window_enabled", true);
                rule.put("start_min", startHour24 * 60 + startMin);
                rule.put("end_min", endHour24 * 60 + endMin);
            } else {
                rule.put("window_enabled", false);
            }

            if (lockForYear) {
                rule.put("locked_until_wall", System.currentTimeMillis() + MIN_SELF_LOCK_MS);
            }

            appsObj.put(enc, rule);
            prefs.edit().putString(KEY_APPS_JSON, appsObj.toString()).commit();

            if (listener != null) listener.onPolicyUpdated();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    /** فحص نافذة الوقت (يدعم الأوقات التي تعبر منتصف الليل) */
    public static boolean isOutsideAllowedWindow(JSONObject rule) {
        if (rule == null || !rule.optBoolean("window_enabled", false)) return false;
        int startMin = rule.optInt("start_min", -1);
        int endMin = rule.optInt("end_min", -1);
        if (startMin < 0 || endMin < 0 || startMin == endMin) return false;

        Calendar cal = Calendar.getInstance();
        int nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);

        boolean inside;
        if (startMin < endMin) {
            inside = (nowMin >= startMin && nowMin < endMin);
        } else {
            inside = (nowMin >= startMin || nowMin < endMin);
        }
        return !inside;
    }

    // ============================================================
    // 2. دوال قراءة العداد والحالة لعرضها في الواجهة
    // ============================================================

    public static long getAppUsedMs(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return 0L;
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String enc = encodePkg(pkg);
        JSONObject rule = getAppsJsonObject(prefs).optJSONObject(enc);
        if (rule != null) {
            int cyc = Math.max(1, rule.optInt("cycle_hours", 24));
            ensureAppCycleFresh(prefs, enc, cyc);
        }
        return prefs.getLong(PREFIX_APP_USED_MS + enc, 0L);
    }

    public static int getAppLimitMinutes(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return 0;
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        JSONObject rule = getAppsJsonObject(prefs).optJSONObject(encodePkg(pkg));
        return rule != null ? rule.optInt("limit_minutes", 0) : 0;
    }

    public static String getAppStatusLabelForUI(Context ctx, String pkg) {
        if (ctx == null || pkg == null) return "مفتوح بدون قيود";
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        JSONObject rule = getAppsJsonObject(prefs).optJSONObject(encodePkg(pkg));
        if (rule == null) return "مفتوح بدون قيود";
        if (rule.optBoolean("blocked", false)) return "🔒 محظور بالكامل";

        StringBuilder sb = new StringBuilder();
        int lim = rule.optInt("limit_minutes", 0);
        if (lim > 0) {
            long usedMin = getAppUsedMs(ctx, pkg) / 60000L;
            sb.append("استخدمت ").append(usedMin).append(" د من ").append(lim).append(" د");
        }
        if (rule.optBoolean("window_enabled", false)) {
            int s = rule.optInt("start_min", 0);
            int e = rule.optInt("end_min", 0);
            if (sb.length() > 0) sb.append("  •  ");
            sb.append("من ").append(TimeWindowPickerDialog.formatNaturalArabicTime(s / 60, s % 60))
              .append(" لـ ").append(TimeWindowPickerDialog.formatNaturalArabicTime(e / 60, e % 60));
        }
        return sb.length() > 0 ? sb.toString() : "مفتوح بدون قيود";
    }

    // ============================================================
    // 3. التحديثات اللحظية من لوحة تحكم الدعم / المشرف (تتجاوز القفل المحلي)
    // ============================================================

    public static void applyPolicyStreamPayload(Context ctx, String dataStr) {
        if (ctx == null || dataStr == null) return;
        try {
            JSONObject wrapper = new JSONObject(dataStr);
            String path = wrapper.optString("path", "");
            SharedPreferences prefs = ctx.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);

            if ("/".equals(path)) {
                JSONObject data = wrapper.optJSONObject("data");
                if (data != null) {
                    applyFullPolicyObject(ctx, prefs, data);
                }
            } else if ("/device_lock_until".equals(path)) {
                long lockUntil = wrapper.isNull("data") ? 0L : wrapper.optLong("data", 0L);
                saveLockDeadline(ctx, prefs, lockUntil, true);
            } else if ("/self_lock_until".equals(path)) {
                long selfLockUntil = wrapper.isNull("data") ? 0L : wrapper.optLong("data", 0L);
                saveSelfLockDeadlineFromRemote(ctx, prefs, selfLockUntil);
            } else if ("/device_lock_message".equals(path)) {
                String msg = wrapper.isNull("data") ? "" : wrapper.optString("data", "");
                prefs.edit().putString(KEY_LOCK_MSG, msg).commit();
            } else if ("/global_limit_minutes".equals(path)) {
                int mins = wrapper.isNull("data") ? 0 : wrapper.optInt("data", 0);
                prefs.edit().putInt(KEY_GLOBAL_LIMIT_MIN, Math.max(0, mins)).commit();
                if (mins > 0) {
                    showPolicyToast(ctx, "تم تحديث وقت الهاتف إلى " + mins + " دقيقة من قِبل الدعم");
                } else {
                    showPolicyToast(ctx, "تم إلغاء الحد اليومي للهاتف من قِبل الدعم");
                }
            } else if ("/global_cycle_hours".equals(path)) {
                int hrs = wrapper.isNull("data") ? 24 : wrapper.optInt("data", 24);
                prefs.edit().putInt(KEY_GLOBAL_CYCLE_HOURS, Math.max(1, hrs)).commit();
            } else if ("/reset_counters_token".equals(path)) {
                long token = wrapper.isNull("data") ? 0L : wrapper.optLong("data", 0L);
                handleResetToken(ctx, prefs, token);
            } else if (path.startsWith("/apps/")) {
                String encPkg = path.substring(6);
                if (encPkg.contains("/")) {
                    encPkg = encPkg.substring(0, encPkg.indexOf('/'));
                }
                JSONObject appsObj = getAppsJsonObject(prefs);
                if (path.equals("/apps/" + encPkg)) {
                    JSONObject rule = wrapper.optJSONObject("data");
                    String realPkg = encPkg.replace("_DOT_", ".");
                    String appName = getAppLabel(ctx, realPkg);

                    if (rule != null) {
                        appsObj.put(encPkg, rule);
                        if (rule.optBoolean("exempt", false)) {
                            showPolicyToast(ctx, "تم السماح بتطبيق " + appName + " الآن من قِبل الدعم");
                        } else if (rule.optBoolean("blocked", false)) {
                            showPolicyToast(ctx, "تم تعطيل " + appName + " الآن من قِبل الدعم");
                        } else if (rule.optInt("limit_minutes", 0) > 0) {
                            int lim = rule.optInt("limit_minutes", 0);
                            int cyc = Math.max(1, rule.optInt("cycle_hours", 24));
                            showPolicyToast(ctx, "تم تحديث وقت " + appName + " إلى " + lim + " دقيقة كل " + cyc + " ساعة");
                        } else {
                            showPolicyToast(ctx, "تم فك الحظر عن " + appName + " الآن");
                        }
                    } else {
                        appsObj.remove(encPkg);
                        showPolicyToast(ctx, "تم فك القيود عن " + appName + " الآن");
                    }
                    prefs.edit().putString(KEY_APPS_JSON, appsObj.toString()).commit();
                }
            } else if ("/apps".equals(path)) {
                JSONObject appsObj = wrapper.optJSONObject("data");
                prefs.edit().putString(KEY_APPS_JSON, appsObj != null ? appsObj.toString() : "{}").commit();
            }

            if (listener != null) {
                listener.onPolicyUpdated();
            }
        } catch (Exception ignored) {
        }
    }

    private static void saveSelfLockDeadlineFromRemote(Context ctx, SharedPreferences prefs, long selfLockWall) {
        long rem = selfLockWall - System.currentTimeMillis();
        if (selfLockWall <= 0L || rem <= 0L) {
            prefs.edit()
                    .putLong(KEY_SELF_LOCK_UNTIL_WALL, 0L)
                    .putLong(KEY_SELF_LOCK_UNTIL_ELAPSED, 0L)
                    .commit();
            showPolicyToast(ctx, "تم فتح تعديل إعدادات الوقت الآن من قِبل الدعم");
        } else {
            prefs.edit()
                    .putLong(KEY_SELF_LOCK_UNTIL_WALL, selfLockWall)
                    .putLong(KEY_SELF_LOCK_UNTIL_ELAPSED, SystemClock.elapsedRealtime() + rem)
                    .commit();
        }
    }

    private static void applyFullPolicyObject(Context ctx, SharedPreferences prefs, JSONObject data) {
        if (data.has("device_lock_until")) {
            saveLockDeadline(ctx, prefs, data.optLong("device_lock_until", 0L), true);
        }
        if (data.has("self_lock_until")) {
            saveSelfLockDeadlineFromRemote(ctx, prefs, data.optLong("self_lock_until", 0L));
        }
        if (data.has("device_lock_message")) {
            prefs.edit().putString(KEY_LOCK_MSG, data.optString("device_lock_message", "")).commit();
        }
        if (data.has("global_limit_minutes")) {
            prefs.edit().putInt(KEY_GLOBAL_LIMIT_MIN, Math.max(0, data.optInt("global_limit_minutes", 0))).commit();
        }
        if (data.has("global_cycle_hours")) {
            prefs.edit().putInt(KEY_GLOBAL_CYCLE_HOURS, Math.max(1, data.optInt("global_cycle_hours", 24))).commit();
        }
        if (data.has("reset_counters_token")) {
            handleResetToken(ctx, prefs, data.optLong("reset_counters_token", 0L));
        }
        if (data.has("apps")) {
            JSONObject appsObj = data.optJSONObject("apps");
            prefs.edit().putString(KEY_APPS_JSON, appsObj != null ? appsObj.toString() : "{}").commit();
        }
    }

    private static void saveLockDeadline(Context ctx, SharedPreferences prefs, long lockUntilWall, boolean notifyUser) {
        long nowWall = System.currentTimeMillis();
        long oldWall = prefs.getLong(KEY_LOCK_UNTIL_WALL, 0L);
        boolean wasLocked = oldWall > nowWall;
        long remaining = lockUntilWall - nowWall;

        if (lockUntilWall <= 0L || remaining <= 0L) {
            prefs.edit()
                    .putLong(KEY_LOCK_UNTIL_WALL, 0L)
                    .putLong(KEY_LOCK_UNTIL_ELAPSED, 0L)
                    .commit();
            if (notifyUser && wasLocked) {
                showPolicyToast(ctx, "تم فك إيقاف الهاتف الآن، يمكنك استخدامه");
            }
        } else {
            long elapsedDeadline = SystemClock.elapsedRealtime() + remaining;
            prefs.edit()
                    .putLong(KEY_LOCK_UNTIL_WALL, lockUntilWall)
                    .putLong(KEY_LOCK_UNTIL_ELAPSED, elapsedDeadline)
                    .commit();
            if (notifyUser && (!wasLocked || Math.abs(lockUntilWall - oldWall) > 15000L)) {
                showPolicyToast(ctx, "تم إيقاف الهاتف الآن بأمر المشرف لمدة " + formatArabicRemaining(remaining));
            }
        }
    }

    private static void handleResetToken(Context ctx, SharedPreferences prefs, long newToken) {
        long oldToken = prefs.getLong(KEY_RESET_TOKEN, 0L);
        if (newToken > 0L && newToken != oldToken) {
            resetAllCounters(ctx, prefs);
            prefs.edit().putLong(KEY_RESET_TOKEN, newToken).commit();
        }
    }

    private static void resetAllCounters(Context ctx, SharedPreferences prefs) {
        SharedPreferences.Editor ed = prefs.edit();
        ed.putLong(KEY_GLOBAL_USED_MS, 0L);
        ed.putLong(KEY_GLOBAL_CYCLE_WALL, 0L);
        ed.putLong(KEY_GLOBAL_CYCLE_ELAPSED, 0L);
        ed.putLong(KEY_GLOBAL_REPORTED_UNLOCK, 0L);
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith(PREFIX_APP_USED_MS)
                    || key.startsWith(PREFIX_APP_CYCLE_WALL)
                    || key.startsWith(PREFIX_APP_CYCLE_ELAPSED)
                    || key.startsWith(PREFIX_APP_REPORTED_UNLOCK)) {
                ed.remove(key);
            }
        }
        ed.commit();
        RemoteControlManager.clearLiveTimers(ctx);
    }

    private static long getElapsedSinceCycleStart(long startWall, long startElapsed) {
        if (startWall <= 0L) return -1L;
        long nowElapsed = SystemClock.elapsedRealtime();
        if (startElapsed > 0L && nowElapsed >= startElapsed) {
            return nowElapsed - startElapsed;
        }
        long wallDiff = System.currentTimeMillis() - startWall;
        return Math.max(0L, wallDiff);
    }

    private static void ensureGlobalCycleFresh(SharedPreferences prefs) {
        int cycleHrs = Math.max(1, prefs.getInt(KEY_GLOBAL_CYCLE_HOURS, 24));
        long cycleMs = cycleHrs * 3600000L;
        long startWall = prefs.getLong(KEY_GLOBAL_CYCLE_WALL, 0L);
        long startElapsed = prefs.getLong(KEY_GLOBAL_CYCLE_ELAPSED, 0L);
        long elapsed = getElapsedSinceCycleStart(startWall, startElapsed);

        if (elapsed < 0L || elapsed >= cycleMs) {
            prefs.edit()
                    .putLong(KEY_GLOBAL_USED_MS, 0L)
                    .putLong(KEY_GLOBAL_CYCLE_WALL, System.currentTimeMillis())
                    .putLong(KEY_GLOBAL_CYCLE_ELAPSED, SystemClock.elapsedRealtime())
                    .putLong(KEY_GLOBAL_REPORTED_UNLOCK, 0L)
                    .apply();
        }
    }

    private static void ensureAppCycleFresh(SharedPreferences prefs, String enc, int cycleHrs) {
        long cycleMs = Math.max(1, cycleHrs) * 3600000L;
        long startWall = prefs.getLong(PREFIX_APP_CYCLE_WALL + enc, 0L);
        long startElapsed = prefs.getLong(PREFIX_APP_CYCLE_ELAPSED + enc, 0L);
        long elapsed = getElapsedSinceCycleStart(startWall, startElapsed);

        if (elapsed < 0L || elapsed >= cycleMs) {
            prefs.edit()
                    .putLong(PREFIX_APP_USED_MS + enc, 0L)
                    .putLong(PREFIX_APP_CYCLE_WALL + enc, System.currentTimeMillis())
                    .putLong(PREFIX_APP_CYCLE_ELAPSED + enc, SystemClock.elapsedRealtime())
                    .putLong(PREFIX_APP_REPORTED_UNLOCK + enc, 0L)
                    .apply();
        }
    }

    // يُستدعى كل 5 ثواني من MyAccessibilityService عندما تكون الشاشة مضاءة
    public static void addUsageTick(Context ctx, String activePkg, long deltaMs) {
        if (ctx == null || deltaMs <= 0) return;
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);

        int globalLimitMin = prefs.getInt(KEY_GLOBAL_LIMIT_MIN, 0);
        if (globalLimitMin > 0) {
            ensureGlobalCycleFresh(prefs);
            long globalUsed = prefs.getLong(KEY_GLOBAL_USED_MS, 0L) + deltaMs;
            prefs.edit().putLong(KEY_GLOBAL_USED_MS, globalUsed).apply();

            if (globalUsed >= globalLimitMin * 60000L) {
                long rem = getRemainingGlobalCycleMs(ctx);
                long unlockAt = System.currentTimeMillis() + rem;
                long reported = prefs.getLong(KEY_GLOBAL_REPORTED_UNLOCK, 0L);
                if (rem > 0L && Math.abs(unlockAt - reported) > 15000L) {
                    prefs.edit().putLong(KEY_GLOBAL_REPORTED_UNLOCK, unlockAt).apply();
                    RemoteControlManager.reportLiveTimer(ctx, "global", unlockAt);
                    showPolicyToast(ctx, "انتهى وقت استخدام الهاتف الآن، سيعود للعمل بعد " + formatArabicRemaining(rem) + " من الآن");
                }
            }
        }

        if (activePkg != null && !activePkg.isEmpty() && !isSystemSafePackage(ctx, activePkg)) {
            String enc = encodePkg(activePkg);
            JSONObject appsObj = getAppsJsonObject(prefs);
            JSONObject rule = appsObj.optJSONObject(enc);
            if (rule != null && !rule.optBoolean("exempt", false) && !rule.optBoolean("blocked", false)) {
                int limitMin = rule.optInt("limit_minutes", 0);
                if (limitMin > 0) {
                    int cycleHrs = Math.max(1, rule.optInt("cycle_hours", 24));
                    ensureAppCycleFresh(prefs, enc, cycleHrs);

                    long appUsed = prefs.getLong(PREFIX_APP_USED_MS + enc, 0L) + deltaMs;
                    prefs.edit().putLong(PREFIX_APP_USED_MS + enc, appUsed).apply();

                    if (appUsed >= limitMin * 60000L) {
                        long rem = getRemainingAppCycleMs(ctx, activePkg);
                        long unlockAt = System.currentTimeMillis() + rem;
                        long reported = prefs.getLong(PREFIX_APP_REPORTED_UNLOCK + enc, 0L);
                        if (rem > 0L && Math.abs(unlockAt - reported) > 15000L) {
                            prefs.edit().putLong(PREFIX_APP_REPORTED_UNLOCK + enc, unlockAt).apply();
                            RemoteControlManager.reportLiveTimer(ctx, enc, unlockAt);
                            String appName = getAppLabel(ctx, activePkg);
                            showPolicyToast(ctx, "تم تعطيل " + appName + " الآن، لا يمكنك استخدامه إلا بعد " + formatArabicRemaining(rem) + " من الآن");
                        }
                    }
                }
            }
        }
    }

    public static long getRemainingLockMs(Context ctx) {
        if (ctx == null) return 0L;
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        long elapsedDeadline = prefs.getLong(KEY_LOCK_UNTIL_ELAPSED, 0L);
        long wallDeadline = prefs.getLong(KEY_LOCK_UNTIL_WALL, 0L);

        if (wallDeadline <= 0L) return 0L;

        long remElapsed = elapsedDeadline - SystemClock.elapsedRealtime();
        long remWall = wallDeadline - System.currentTimeMillis();

        if (elapsedDeadline > 0L && remElapsed > 0L) {
            return remElapsed;
        }
        return remWall > 0L ? remWall : 0L;
    }

    public static boolean isDeviceRemotelyLocked(Context ctx) {
        return getRemainingLockMs(ctx) > 0L;
    }

    public static boolean isGlobalDailyLimitExceeded(Context ctx) {
        if (ctx == null) return false;
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        int limitMin = prefs.getInt(KEY_GLOBAL_LIMIT_MIN, 0);
        if (limitMin <= 0) return false;
        ensureGlobalCycleFresh(prefs);
        long usedMs = prefs.getLong(KEY_GLOBAL_USED_MS, 0L);
        return usedMs >= (limitMin * 60000L);
    }

    public static long getRemainingGlobalCycleMs(Context ctx) {
        if (ctx == null) return 0L;
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        int cycleHrs = Math.max(1, prefs.getInt(KEY_GLOBAL_CYCLE_HOURS, 24));
        long cycleMs = cycleHrs * 3600000L;
        long startWall = prefs.getLong(KEY_GLOBAL_CYCLE_WALL, 0L);
        long startElapsed = prefs.getLong(KEY_GLOBAL_CYCLE_ELAPSED, 0L);
        long elapsed = getElapsedSinceCycleStart(startWall, startElapsed);
        if (elapsed < 0L) return 0L;
        return Math.max(0L, cycleMs - elapsed);
    }

    public static long getRemainingAppCycleMs(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return 0L;
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String enc = encodePkg(pkg);
        JSONObject rule = getAppsJsonObject(prefs).optJSONObject(enc);
        int cycleHrs = (rule != null) ? Math.max(1, rule.optInt("cycle_hours", 24)) : 24;
        long cycleMs = cycleHrs * 3600000L;

        long startWall = prefs.getLong(PREFIX_APP_CYCLE_WALL + enc, 0L);
        long startElapsed = prefs.getLong(PREFIX_APP_CYCLE_ELAPSED + enc, 0L);
        long elapsed = getElapsedSinceCycleStart(startWall, startElapsed);
        if (elapsed < 0L) return 0L;
        return Math.max(0L, cycleMs - elapsed);
    }

    public static String getDeviceLockMessage(Context ctx) {
        if (ctx == null) return "";
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return prefs.getString(KEY_LOCK_MSG, "");
    }

    public static boolean isAppBlockedOrLimitExceeded(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty() || isSystemSafePackage(ctx, pkg)) {
            return false;
        }
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);

        JSONObject appsObj = getAppsJsonObject(prefs);
        String enc = encodePkg(pkg);
        JSONObject rule = appsObj.optJSONObject(enc);
        if (rule == null) return false;

        if (rule.optBoolean("exempt", false)) {
            return false;
        }
        if (rule.optBoolean("blocked", false)) {
            return true;
        }
        if (isOutsideAllowedWindow(rule)) {
            return true;
        }
        int limitMin = rule.optInt("limit_minutes", 0);
        if (limitMin > 0) {
            int cycleHrs = Math.max(1, rule.optInt("cycle_hours", 24));
            ensureAppCycleFresh(prefs, enc, cycleHrs);
            long usedMs = prefs.getLong(PREFIX_APP_USED_MS + enc, 0L);
            return usedMs >= (limitMin * 60000L);
        }
        return false;
    }

    public static boolean isAppPermanentlyBlocked(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return false;
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        JSONObject rule = getAppsJsonObject(prefs).optJSONObject(encodePkg(pkg));
        return rule != null && !rule.optBoolean("exempt", false) && rule.optBoolean("blocked", false);
    }

    public static String getAppRuleMessage(Context ctx, String pkg) {
        if (ctx == null || pkg == null) return "";
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        JSONObject rule = getAppsJsonObject(prefs).optJSONObject(encodePkg(pkg));
        if (rule == null) return "";
        return rule.optString("message", "");
    }

    public static boolean isCallOrEmergencyPackage(String pkg) {
        if (pkg == null) return false;
        String p = pkg.toLowerCase(Locale.ROOT);
        return p.contains("incallui")
                || p.contains("telecom")
                || p.contains("dialer");
    }

    private static boolean isSystemSafePackage(Context ctx, String pkg) {
        if (pkg.equals(ctx.getPackageName())) return true;
        if ("com.android.systemui".equals(pkg) || "android".equals(pkg)) return true;
        return isCallOrEmergencyPackage(pkg);
    }

    private static JSONObject getAppsJsonObject(SharedPreferences prefs) {
        try {
            String raw = prefs.getString(KEY_APPS_JSON, "{}");
            return new JSONObject(raw);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    public static long getMsUntilMidnight() {
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.DAY_OF_YEAR, 1);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long diff = cal.getTimeInMillis() - System.currentTimeMillis();
        return Math.max(0L, diff);
    }

    private static String getAppLabel(Context ctx, String pkg) {
        try {
            PackageManager pm = ctx.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(ai);
            if (label != null && label.length() > 0) return label.toString();
        } catch (Exception ignored) {
        }
        return pkg;
    }

    private static String formatArabicRemaining(long ms) {
        long totalMins = Math.max(1L, ms / 60000L);
        long hrs = totalMins / 60L;
        long mins = totalMins % 60L;
        if (hrs > 0 && mins > 0) return hrs + " ساعة و" + mins + " دقيقة";
        if (hrs > 0) return hrs + " ساعة";
        return mins + " دقيقة";
    }

    private static void showPolicyToast(final Context ctx, final String msg) {
        if (ctx == null || msg == null || msg.isEmpty()) return;
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                try {
                    Toast.makeText(ctx.getApplicationContext(), msg, Toast.LENGTH_LONG).show();
                } catch (Exception ignored) {
                }
            }
        });
    }

    private static void notifyAppLimitSet(final Context ctx, final String pkg, final boolean blocked, final int limitMinutes) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return;
        try {
            String appLabel = pkg;
            try {
                android.content.pm.PackageManager pm = ctx.getPackageManager();
                android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                CharSequence cs = pm.getApplicationLabel(ai);
                if (cs != null && cs.length() > 0) appLabel = cs.toString();
            } catch (Throwable ignored) {}

            final String msg;
            if (blocked) {
                msg = "تم حظر تطبيق (" + appLabel + ") بواسطة المشرف";
            } else if (limitMinutes > 0) {
                String dur;
                if (limitMinutes == 60) dur = "ساعة واحدة";
                else if (limitMinutes == 120) dur = "ساعتين";
                else if (limitMinutes % 60 == 0) dur = (limitMinutes / 60) + " ساعات";
                else dur = limitMinutes + " دقيقة";
                msg = "تم تحديد وقت استخدام (" + appLabel + ") لك: " + dur;
            } else {
                msg = "تم رفع القيود عن تطبيق (" + appLabel + ")";
            }

            new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                @Override
                public void run() {
                    try {
                        android.widget.Toast.makeText(ctx.getApplicationContext(), msg, android.widget.Toast.LENGTH_LONG).show();
                    } catch (Throwable ignored) {}
                }
            });

            android.app.NotificationManager nm = (android.app.NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                String chId = "sk_policy_alerts";
                if (android.os.Build.VERSION.SDK_INT >= 26) {
                    android.app.NotificationChannel ch = new android.app.NotificationChannel(
                            chId, "تنبيهات تحديد الوقت", android.app.NotificationManager.IMPORTANCE_HIGH);
                    nm.createNotificationChannel(ch);
                }
                android.app.Notification.Builder nb = android.os.Build.VERSION.SDK_INT >= 26
                        ? new android.app.Notification.Builder(ctx, chId)
                        : new android.app.Notification.Builder(ctx);
                nb.setSmallIcon(android.R.drawable.ic_dialog_info)
                  .setContentTitle("TheSalafikiller")
                  .setContentText(msg)
                  .setAutoCancel(true);
                nm.notify((pkg.hashCode() & 0x7fff) + 4000, nb.build());
            }
        } catch (Throwable ignored) {}
    }

}
