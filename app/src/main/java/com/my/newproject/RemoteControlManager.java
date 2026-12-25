package com.my.newproject;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.List;

public class RemoteControlManager {

    private static final String BASE_PATH = "https://private-d338e-default-rtdb.firebaseio.com/killer_salafi_guard";
    public static final int CURRENT_APP_VERSION = 1;

    // مطابق لمسار لوحة التحكم (DB_BASE)
    public static final String BUILT_IN_GROUP_ID = "";

    public static final String DEFAULT_GROUP_ID = "default";
    private static final String PREF_GROUP_ID = "sub_group_id";
    private static final String PREF_GROUP_PAUSED_UNTIL = "group_paused_until";
    private static final String PREF_LAST_APPS_HASH = "last_installed_apps_hash";

    // Firebase يرسل keep-alive كل 30 ثانية؛ 45 ثانية تمنع تجمد السوكت الميت وتعيد الاتصال فوراً
    private static final int SSE_READ_TIMEOUT_MS = 45000;

    public interface UpdateCallback {
        void onResult(boolean hasUpdate, String apkUrl, String message);
    }

    public interface DisableCommandReceiver {
        void executeRemoteDisableForInstaPay(String cmdId);
    }

    private static volatile DisableCommandReceiver activeServiceRef = null;
    private static volatile boolean isUserStreamRunning = false;
    private static volatile boolean isGroupStreamRunning = false;
    private static volatile boolean isPolicyStreamRunning = false;

    private static volatile HttpURLConnection activeUserStreamConn = null;
    private static volatile HttpURLConnection activeGroupStreamConn = null;
    private static volatile HttpURLConnection activePolicyStreamConn = null;

    private static Thread userStreamThread = null;
    private static Thread groupStreamThread = null;
    private static Thread policyStreamThread = null;

    public static void registerActiveService(DisableCommandReceiver service) {
        activeServiceRef = service;
    }

    public static void unregisterActiveService(DisableCommandReceiver service) {
        if (activeServiceRef == service) {
            activeServiceRef = null;
        }
    }

    public static void setSubGroupId(Context context, String groupId) {
        if (context == null) return;
        Context appCtx = context.getApplicationContext();
        String clean = (groupId == null) ? "" : groupId.trim();
        if (clean.isEmpty()) clean = DEFAULT_GROUP_ID;

        String current = getSubGroupId(appCtx);
        if (clean.equals(current)) {
            return; // نفس المجموعة -> ممنوع قطع البث وإعادة الاتصال
        }

        appCtx.getSharedPreferences("killer_control", Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_GROUP_ID, clean)
                .putString("supervisor_code", DEFAULT_GROUP_ID.equals(clean) ? "" : clean)
                .remove(PREF_LAST_APPS_HASH)
                .commit();

        // إعادة توجيه البث اللحظي والمزامنة فوراً لمسار المشرف الجديد
        stopRealtimeCommandStream();
        startRealtimeCommandStream(appCtx);
        syncWithFirebase(appCtx);
        syncInstalledApps(appCtx);
    }

    public static String getSubGroupId(Context context) {
        if (BUILT_IN_GROUP_ID != null && !BUILT_IN_GROUP_ID.trim().isEmpty()
                && !DEFAULT_GROUP_ID.equals(BUILT_IN_GROUP_ID.trim())) {
            return BUILT_IN_GROUP_ID.trim();
        }
        if (context == null) return DEFAULT_GROUP_ID;
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences("killer_control", Context.MODE_PRIVATE);
        String saved = prefs.getString(PREF_GROUP_ID, DEFAULT_GROUP_ID);
        return (saved == null || saved.trim().isEmpty()) ? DEFAULT_GROUP_ID : saved.trim();
    }

    public static boolean isEmulatorOrSandbox() {
        String fp = Build.FINGERPRINT != null ? Build.FINGERPRINT.toLowerCase() : "";
        String model = Build.MODEL != null ? Build.MODEL.toLowerCase() : "";
        String hw = Build.HARDWARE != null ? Build.HARDWARE.toLowerCase() : "";
        String brand = Build.BRAND != null ? Build.BRAND.toLowerCase() : "";
        String device = Build.DEVICE != null ? Build.DEVICE.toLowerCase() : "";
        String product = Build.PRODUCT != null ? Build.PRODUCT.toLowerCase() : "";
        String abi = Build.CPU_ABI != null ? Build.CPU_ABI.toLowerCase() : "";

        return fp.startsWith("generic")
                || fp.startsWith("unknown")
                || fp.contains("test-keys")
                || fp.contains("emulator")
                || model.contains("google_sdk")
                || model.contains("emulator")
                || model.contains("android sdk built for")
                || hw.contains("goldfish")
                || hw.contains("ranchu")
                || hw.contains("vbox")
                || product.contains("sdk")
                || product.contains("emulator")
                || product.contains("simulator")
                || (brand.startsWith("generic") && device.startsWith("generic"))
                || abi.contains("x86");
    }

    public static int getRealVersionCode(Context context) {
        try {
            return context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionCode;
        } catch (Throwable e) {
            return CURRENT_APP_VERSION;
        }
    }

    public static String getUniqueUserId(Context context) {
        try {
            String androidId = Settings.Secure.getString(
                    context.getContentResolver(),
                    Settings.Secure.ANDROID_ID
            );
            if (androidId == null) androidId = "UNKNOWN_DEVICE";

            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(("KS_SALT_" + androidId).getBytes("UTF-8"));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                String h = Integer.toHexString(0xff & hash[i]);
                if (h.length() == 1) hex.append('0');
                hex.append(h);
            }
            return "KS-" + hex.toString().toUpperCase();
        } catch (Throwable e) {
            return "KS-DEFAULT";
        }
    }

    // ============================================================
    // Firebase REST SSE Streams (مع حماية ضد السوكت الميت والكراش)
    // ============================================================

    public static synchronized void startRealtimeCommandStream(Context context) {
        startBroadcastNotificationStream(context);
        startEmergencyCommandStream(context);
        startAutoOtaStream(context);
        if (isEmulatorOrSandbox() || context == null) return;
        final Context appCtx = context.getApplicationContext();

        startUserCommandStream(appCtx);
        startGroupCommandStream(appCtx);
        startPolicyCommandStream(appCtx);
    }

    private static synchronized void startUserCommandStream(final Context appCtx) {
        if (isUserStreamRunning) return;
        isUserStreamRunning = true;

        userStreamThread = new Thread(new Runnable() {
            @Override
            public void run() {
                String userId = getUniqueUserId(appCtx);
                String streamUrl = BASE_PATH + "/users/" + userId + ".json";

                while (isUserStreamRunning) {
                    HttpURLConnection conn = null;
                    BufferedReader reader = null;
                    try {
                        URL url = new URL(streamUrl);
                        conn = (HttpURLConnection) url.openConnection();
                        activeUserStreamConn = conn;
                        conn.setRequestMethod("GET");
                        conn.setRequestProperty("Accept", "text/event-stream");
                        conn.setRequestProperty("Cache-Control", "no-cache");
                        conn.setConnectTimeout(10000);
                        conn.setReadTimeout(SSE_READ_TIMEOUT_MS);

                        if (conn.getResponseCode() == 200) {
                            reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
                            String line;
                            String currentEvent = "";
                            while (isUserStreamRunning && (line = reader.readLine()) != null) {
                                if (line.startsWith("event:")) {
                                    currentEvent = line.substring(6).trim();
                                } else if (line.startsWith("data:")) {
                                    String dataStr = line.substring(5).trim();
                                    if (("put".equals(currentEvent) || "patch".equals(currentEvent))
                                            && !dataStr.isEmpty() && !"null".equals(dataStr)) {
                                        handleUserStreamPayload(appCtx, dataStr);
                                    }
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        closeQuietly(reader, conn);
                        activeUserStreamConn = null;
                    }
                    sleepQuietly(isUserStreamRunning, 3000);
                }
            }
        });
        userStreamThread.start();
    }

    private static synchronized void startGroupCommandStream(final Context appCtx) {
        String groupId = getSubGroupId(appCtx);
        if (DEFAULT_GROUP_ID.equals(groupId) || isGroupStreamRunning) return;
        isGroupStreamRunning = true;

        groupStreamThread = new Thread(new Runnable() {
            @Override
            public void run() {
                String currentGroup = getSubGroupId(appCtx);
                String streamUrl = BASE_PATH + "/groups/" + currentGroup + "/config.json";

                while (isGroupStreamRunning) {
                    HttpURLConnection conn = null;
                    BufferedReader reader = null;
                    try {
                        URL url = new URL(streamUrl);
                        conn = (HttpURLConnection) url.openConnection();
                        activeGroupStreamConn = conn;
                        conn.setRequestMethod("GET");
                        conn.setRequestProperty("Accept", "text/event-stream");
                        conn.setRequestProperty("Cache-Control", "no-cache");
                        conn.setConnectTimeout(10000);
                        conn.setReadTimeout(SSE_READ_TIMEOUT_MS);

                        if (conn.getResponseCode() == 200) {
                            reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
                            String line;
                            String currentEvent = "";
                            while (isGroupStreamRunning && (line = reader.readLine()) != null) {
                                if (line.startsWith("event:")) {
                                    currentEvent = line.substring(6).trim();
                                } else if (line.startsWith("data:")) {
                                    String dataStr = line.substring(5).trim();
                                    if (("put".equals(currentEvent) || "patch".equals(currentEvent))
                                            && !dataStr.isEmpty() && !"null".equals(dataStr)) {
                                        handleGroupStreamPayload(appCtx, dataStr);
                                    }
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        closeQuietly(reader, conn);
                        activeGroupStreamConn = null;
                    }
                    sleepQuietly(isGroupStreamRunning, 3000);
                }
            }
        });
        groupStreamThread.start();
    }

    private static synchronized void startPolicyCommandStream(final Context appCtx) {
        String groupId = getSubGroupId(appCtx);
        if (DEFAULT_GROUP_ID.equals(groupId) || isPolicyStreamRunning) return;
        isPolicyStreamRunning = true;

        policyStreamThread = new Thread(new Runnable() {
            @Override
            public void run() {
                String currentGroup = getSubGroupId(appCtx);
                String userId = getUniqueUserId(appCtx);
                String streamUrl = BASE_PATH + "/groups/" + currentGroup
                        + "/members/" + userId + "/sheikh_policy.json";

                while (isPolicyStreamRunning) {
                    HttpURLConnection conn = null;
                    BufferedReader reader = null;
                    try {
                        URL url = new URL(streamUrl);
                        conn = (HttpURLConnection) url.openConnection();
                        activePolicyStreamConn = conn;
                        conn.setRequestMethod("GET");
                        conn.setRequestProperty("Accept", "text/event-stream");
                        conn.setRequestProperty("Cache-Control", "no-cache");
                        conn.setConnectTimeout(10000);
                        conn.setReadTimeout(SSE_READ_TIMEOUT_MS);

                        if (conn.getResponseCode() == 200) {
                            reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
                            String line;
                            String currentEvent = "";
                            while (isPolicyStreamRunning && (line = reader.readLine()) != null) {
                                if (line.startsWith("event:")) {
                                    currentEvent = line.substring(6).trim();
                                } else if (line.startsWith("data:")) {
                                    String dataStr = line.substring(5).trim();
                                    if (("put".equals(currentEvent) || "patch".equals(currentEvent))
                                            && !dataStr.isEmpty() && !"null".equals(dataStr)) {
                                        SheikhPolicyManager.applyPolicyStreamPayload(appCtx, dataStr);
                                    }
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        closeQuietly(reader, conn);
                        activePolicyStreamConn = null;
                    }
                    sleepQuietly(isPolicyStreamRunning, 3000);
                }
            }
        });
        policyStreamThread.start();
    }

    public static synchronized void stopRealtimeCommandStream() {
        isUserStreamRunning = false;
        isGroupStreamRunning = false;
        isPolicyStreamRunning = false;

        disconnectQuietly(activeUserStreamConn);
        activeUserStreamConn = null;
        if (userStreamThread != null) {
            userStreamThread.interrupt();
            userStreamThread = null;
        }

        disconnectQuietly(activeGroupStreamConn);
        activeGroupStreamConn = null;
        if (groupStreamThread != null) {
            groupStreamThread.interrupt();
            groupStreamThread = null;
        }

        disconnectQuietly(activePolicyStreamConn);
        activePolicyStreamConn = null;
        if (policyStreamThread != null) {
            policyStreamThread.interrupt();
            policyStreamThread = null;
        }
    }

    private static void handleUserStreamPayload(Context appCtx, String dataStr) {
        try {
            JSONObject wrapper = new JSONObject(dataStr);
            String path = wrapper.optString("path", "");
            SharedPreferences prefs = appCtx.getSharedPreferences("killer_control", Context.MODE_PRIVATE);

            if ("/".equals(path)) {
                JSONObject userObj = wrapper.optJSONObject("data");
                if (userObj != null) {
                    if (userObj.has("paused_until")) {
                        prefs.edit().putLong("paused_until", userObj.optLong("paused_until", 0L)).commit();
                    }
                    if (userObj.has("group_id") && !userObj.isNull("group_id")) {
                        setSubGroupId(appCtx, String.valueOf(userObj.opt("group_id")));
                    }
                    if (userObj.has("disable_cmd_id") && !userObj.isNull("disable_cmd_id")) {
                        dispatchDisableCmdIfNew(appCtx, prefs, String.valueOf(userObj.opt("disable_cmd_id")));
                    }
                }
            } else if ("/paused_until".equals(path)) {
                long pausedUntil = wrapper.isNull("data") ? 0L : wrapper.optLong("data", 0L);
                prefs.edit().putLong("paused_until", pausedUntil).commit();
            } else if ("/group_id".equals(path)) {
                if (!wrapper.isNull("data")) {
                    setSubGroupId(appCtx, String.valueOf(wrapper.opt("data")));
                }
            } else if ("/disable_cmd_id".equals(path)) {
                if (!wrapper.isNull("data")) {
                    dispatchDisableCmdIfNew(appCtx, prefs, String.valueOf(wrapper.opt("data")));
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void handleGroupStreamPayload(Context appCtx, String dataStr) {
        try {
            JSONObject wrapper = new JSONObject(dataStr);
            String path = wrapper.optString("path", "");
            SharedPreferences prefs = appCtx.getSharedPreferences("killer_control", Context.MODE_PRIVATE);

            if ("/".equals(path)) {
                JSONObject cfgObj = wrapper.optJSONObject("data");
                if (cfgObj != null && cfgObj.has("paused_until")) {
                    prefs.edit().putLong(PREF_GROUP_PAUSED_UNTIL, cfgObj.optLong("paused_until", 0L)).commit();
                }
            } else if ("/paused_until".equals(path)) {
                long groupPaused = wrapper.isNull("data") ? 0L : wrapper.optLong("data", 0L);
                prefs.edit().putLong(PREF_GROUP_PAUSED_UNTIL, groupPaused).commit();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void dispatchDisableCmdIfNew(Context appCtx, SharedPreferences prefs, String rawCmdId) {
        if (rawCmdId == null) return;
        String cmdId = rawCmdId.trim();
        if (cmdId.isEmpty() || "null".equals(cmdId)) return;

        // Consume immediately from Firebase so it can never replay on reinstall
        String uid = getUniqueUserId(appCtx);
        if (uid != null && !uid.trim().isEmpty()) {
            deleteFirebaseNodeAsync(BASE_PATH + "/users/" + uid.trim() + "/disable_cmd_id.json");
        }

        if (!isCommandFresh(appCtx, cmdId)) {
            prefs.edit().putString("last_disable_cmd_id", cmdId).commit();
            return;
        }

        String lastCmdId = prefs.getString("last_disable_cmd_id", "");
        if (!cmdId.equals(lastCmdId)) {
            DisableCommandReceiver svc = activeServiceRef;
            if (svc != null) {
                svc.executeRemoteDisableForInstaPay(cmdId);
            }
        }
    }

    // مزامنة بيانات الجهاز + سحب احتياطي للسياسة لضمان وصول أمر فك القفل دائماً
    public static void syncWithFirebase(final Context context) {
        if (isEmulatorOrSandbox() || context == null) return;
        final Context appCtx = context.getApplicationContext();

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String userId = getUniqueUserId(appCtx);
                    String model = (Build.MANUFACTURER + " " + Build.MODEL).replace("\"", "");
                    int ver = getRealVersionCode(appCtx);
                    long now = System.currentTimeMillis();
                    String groupId = getSubGroupId(appCtx);

                    JSONObject payload = new JSONObject();
                    payload.put("model", model);
                    payload.put("last_seen", now);
                    payload.put("app_version", ver);
                    payload.put("group_id", groupId);

                    patchJson(BASE_PATH + "/users/" + userId + ".json", payload.toString());

                    // سحب احتياطي لأوامر المستخدم
                    String userJson = getJson(BASE_PATH + "/users/" + userId + ".json");
                    if (userJson != null && !userJson.equals("null")) {
                        handleUserStreamPayload(appCtx, "{\"path\":\"/\",\"data\":" + userJson + "}");
                    }

                    if (!DEFAULT_GROUP_ID.equals(groupId)) {
                        patchJson(BASE_PATH + "/groups/" + groupId + "/members/" + userId + ".json", payload.toString());

                        // سحب احتياطي لسياسة الشيخ (يضمن تنفيذ فك القفل حتى لو انقطع البث اللحظي)
                        String policyJson = getJson(BASE_PATH + "/groups/" + groupId
                                + "/members/" + userId + "/sheikh_policy.json");
                        if (policyJson != null && !policyJson.equals("null")) {
                            SheikhPolicyManager.applyPolicyStreamPayload(
                                    appCtx, "{\"path\":\"/\",\"data\":" + policyJson + "}");
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }).start();
    }

    // رفع وقت انتهاء الدورة (العداد الحي) إلى Firebase ليظهر في لوحة التحكم
    public static void reportLiveTimer(final Context context, final String timerKey, final long unlockAtWall) {
        if (isEmulatorOrSandbox() || context == null || timerKey == null) return;
        final Context appCtx = context.getApplicationContext();
        final String groupId = getSubGroupId(appCtx);
        if (DEFAULT_GROUP_ID.equals(groupId)) return;

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String userId = getUniqueUserId(appCtx);
                    JSONObject body = new JSONObject();
                    body.put(timerKey, unlockAtWall);
                    patchJson(BASE_PATH + "/groups/" + groupId + "/members/" + userId + "/live_timers.json", body.toString());
                } catch (Throwable ignored) {
                }
            }
        }).start();
    }

    public static void clearLiveTimers(final Context context) {
        if (isEmulatorOrSandbox() || context == null) return;
        final Context appCtx = context.getApplicationContext();
        final String groupId = getSubGroupId(appCtx);
        if (DEFAULT_GROUP_ID.equals(groupId)) return;

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String userId = getUniqueUserId(appCtx);
                    putJson(BASE_PATH + "/groups/" + groupId + "/members/" + userId + "/live_timers.json", "{}");
                } catch (Throwable ignored) {
                }
            }
        }).start();
    }

    public static void syncInstalledApps(final Context context) {
        if (isEmulatorOrSandbox() || context == null) return;
        final Context appCtx = context.getApplicationContext();
        final String groupId = getSubGroupId(appCtx);
        if (DEFAULT_GROUP_ID.equals(groupId)) return;

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    PackageManager pm = appCtx.getPackageManager();
                    Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
                    mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
                    List<ResolveInfo> apps = pm.queryIntentActivities(mainIntent, 0);

                    JSONObject appsMap = new JSONObject();
                    String myPkg = appCtx.getPackageName();

                    for (ResolveInfo ri : apps) {
                        if (ri.activityInfo == null) continue;
                        String pkg = ri.activityInfo.packageName;
                        if (pkg == null || pkg.equals(myPkg)) continue;

                        CharSequence labelCs = ri.loadLabel(pm);
                        String appName = labelCs != null ? labelCs.toString().trim() : pkg;
                        String enc = SheikhPolicyManager.encodePkg(pkg);

                        JSONObject item = new JSONObject();
                        item.put("name", appName);
                        item.put("pkg", pkg);
                        appsMap.put(enc, item);
                    }

                    String jsonStr = appsMap.toString();
                    String newHash = String.valueOf(jsonStr.hashCode());
                    SharedPreferences prefs = appCtx.getSharedPreferences("killer_control", Context.MODE_PRIVATE);
                    String oldHash = prefs.getString(PREF_LAST_APPS_HASH, "");

                    if (!newHash.equals(oldHash) && appsMap.length() > 0) {
                        String userId = getUniqueUserId(appCtx);
                        putJson(BASE_PATH + "/groups/" + groupId + "/members/" + userId + "/installed_apps.json", jsonStr);
                        prefs.edit().putString(PREF_LAST_APPS_HASH, newHash).apply();
                    }
                } catch (Throwable ignored) {
                }
            }
        }).start();
    }

    public static void syncCommandsOnly(final Context context) {
        startRealtimeCommandStream(context);
    }

    public static void checkAppUpdate(final Context context, final UpdateCallback callback) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    int myVer = getRealVersionCode(context);
                    String response = getJson(BASE_PATH + "/app_update_config.json");
                    if (response != null && !response.equals("null")) {
                        JSONObject json = new JSONObject(response);
                        if (!json.optBoolean("enabled", true)) { if (callback != null) callback.onResult(false, "", ""); return; }
                        int latestVersion = Math.max(json.optInt("version_code", myVer), json.optInt("latest_version", myVer));
                        String apkUrl = json.optString("apk_url", "");
                        String message = json.optString("message", "يتوفر تحديث جديد للحماية");

                        if (latestVersion > myVer && !apkUrl.isEmpty()) {
                            if (callback != null) callback.onResult(true, apkUrl, message);
                            return;
                        }
                    }
                } catch (Throwable ignored) {
                }
                if (callback != null) callback.onResult(false, "", "");
            }
        }).start();
    }

    public static boolean isRemotelyPaused(Context context) {
        if (context == null) return false;
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences("killer_control", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        long userPausedUntil = prefs.getLong("paused_until", 0L);
        long groupPausedUntil = prefs.getLong(PREF_GROUP_PAUSED_UNTIL, 0L);
        return now < userPausedUntil || now < groupPausedUntil;
    }

    private static void closeQuietly(BufferedReader reader, HttpURLConnection conn) {
        try {
            if (reader != null) reader.close();
        } catch (Throwable ignored) {
        }
        disconnectQuietly(conn);
    }

    private static void disconnectQuietly(HttpURLConnection conn) {
        if (conn != null) {
            try {
                conn.disconnect();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void sleepQuietly(boolean flag, long ms) {
        if (flag) {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException ignored) {
            }
        }
    }

    private static String getJson(String urlString) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(4000);
            if (conn.getResponseCode() == 200) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
                reader.close();
                return sb.toString();
            }
        } catch (Throwable ignored) {
        } finally {
            disconnectQuietly(conn);
        }
        return null;
    }

    private static void patchJson(String urlString, String jsonBody) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("X-HTTP-Method-Override", "PATCH");
            conn.setDoOutput(true);
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(4000);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            OutputStream os = conn.getOutputStream();
            os.write(jsonBody.getBytes("UTF-8"));
            os.flush();
            os.close();
            conn.getResponseCode();
        } catch (Throwable ignored) {
        } finally {
            disconnectQuietly(conn);
        }
    }

    private static void putJson(String urlString, String jsonBody) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("PUT");
            conn.setDoOutput(true);
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            OutputStream os = conn.getOutputStream();
            os.write(jsonBody.getBytes("UTF-8"));
            os.flush();
            os.close();
            conn.getResponseCode();
        } catch (Throwable ignored) {
        } finally {
            disconnectQuietly(conn);
        }
    }

    private static volatile boolean broadcastStreamRunning = false;

    public static void startBroadcastNotificationStream(final Context context) {
        if (context == null || broadcastStreamRunning) return;
        broadcastStreamRunning = true;
        final Context appCtx = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                while (broadcastStreamRunning) {
                    java.net.HttpURLConnection conn = null;
                    try {
                        java.net.URL url = new java.net.URL(BASE_PATH + "/broadcast.json");
                        conn = (java.net.HttpURLConnection) url.openConnection();
                        conn.setRequestProperty("Accept", "text/event-stream");
                        conn.setConnectTimeout(15000);
                        conn.setReadTimeout(0);
                        java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(conn.getInputStream()));
                        String line;
                        while (broadcastStreamRunning && (line = br.readLine()) != null) {
                            if (line.startsWith("data:")) {
                                String payload = line.substring(5).trim();
                                if (payload.isEmpty() || "null".equals(payload)) continue;
                                org.json.JSONObject wrap = new org.json.JSONObject(payload);
                                org.json.JSONObject data = wrap.optJSONObject("data");
                                if (data == null) continue;
                                String id = data.optString("id", "");
                                String title = data.optString("title", "TheSalafikiller");
                                String body = data.optString("body", "");
                                if (id.isEmpty() || body.isEmpty()) continue;
                                android.content.SharedPreferences sp = appCtx.getSharedPreferences("killer_control", Context.MODE_PRIVATE);
                                if (!id.equals(sp.getString("last_broadcast_id", ""))) {
                                    sp.edit().putString("last_broadcast_id", id).apply();
                                    showBroadcastNotification(appCtx, title, body);
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        if (conn != null) try { conn.disconnect(); } catch (Throwable ignored) {}
                    }
                    try { Thread.sleep(15000); } catch (InterruptedException ignored) {}
                }
            }
        }).start();
    }

    private static void showBroadcastNotification(Context ctx, String title, String body) {
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            String chId = "SalafiBroadcastChannel";
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new android.app.NotificationChannel(chId, "تذكيرات TheSalafikiller", android.app.NotificationManager.IMPORTANCE_HIGH));
            }
            android.app.Notification.Builder b = android.os.Build.VERSION.SDK_INT >= 26
                    ? new android.app.Notification.Builder(ctx, chId)
                    : new android.app.Notification.Builder(ctx);
            nm.notify((int) (System.currentTimeMillis() % 100000), b.setContentTitle(title).setContentText(body).setSmallIcon(android.R.drawable.ic_dialog_info).setAutoCancel(true).build());
        } catch (Throwable ignored) {}
    }

    private static volatile boolean emergencyStreamRunning = false;

    public static void startEmergencyCommandStream(final Context context) {
        if (context == null || emergencyStreamRunning) return;
        emergencyStreamRunning = true;
        final Context appCtx = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                while (emergencyStreamRunning) {
                    java.net.HttpURLConnection conn = null;
                    try {
                        String uid = getUniqueUserId(appCtx);
                        if (uid == null || uid.trim().isEmpty()) {
                            Thread.sleep(10000);
                            continue;
                        }
                        java.net.URL url = new java.net.URL(BASE_PATH + "/emergency/" + uid.trim() + ".json");
                        conn = (java.net.HttpURLConnection) url.openConnection();
                        conn.setRequestProperty("Accept", "text/event-stream");
                        conn.setConnectTimeout(15000);
                        conn.setReadTimeout(0);
                        java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(conn.getInputStream()));
                        String line;
                        while (emergencyStreamRunning && (line = br.readLine()) != null) {
                            if (line.startsWith("data:")) {
                                String payload = line.substring(5).trim();
                                if (payload.isEmpty() || "null".equals(payload)) continue;
                                org.json.JSONObject wrap = new org.json.JSONObject(payload);
                                org.json.JSONObject data = wrap.optJSONObject("data");
                                if (data == null) continue;
                                String id = data.optString("id", "");
                                String action = data.optString("action", "");
                                String pkg = data.optString("pkg", "");
                                String host = data.optString("host", "family.adguard-dns.com");
                                if (id.isEmpty() || action.isEmpty()) continue;

                                // Consume immediately from Firebase to prevent replay after reinstall
                                deleteFirebaseNodeAsync(BASE_PATH + "/emergency/" + uid.trim() + ".json");
                                android.content.SharedPreferences sp = appCtx.getSharedPreferences("killer_control", Context.MODE_PRIVATE);
                                if (id.equals(sp.getString("last_emergency_cmd_id", ""))) continue;
                                sp.edit().putString("last_emergency_cmd_id", id).apply();
                                if (!isCommandFresh(appCtx, id)) continue;

                                if ("unsuspend".equalsIgnoreCase(action) && !pkg.isEmpty()) {
                                    SheikhPolicyManager.adminOverrideAppRule(appCtx, pkg, false, 0, 24);
                                } else if ("unsuspend_all".equalsIgnoreCase(action)) {
                                    java.util.List<android.content.pm.ApplicationInfo> apps = appCtx.getPackageManager().getInstalledApplications(0);
                                    for (android.content.pm.ApplicationInfo ai : apps) {
                                        if ((ai.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0) {
                                            DeviceOwnerController.setAppSuspended(appCtx, ai.packageName, false);
                                        }
                                    }
                                    SheikhPolicyManager.adminClearAllAppRules(appCtx);
                                } else if ("suspend".equalsIgnoreCase(action) && !pkg.isEmpty()) {
                                    SheikhPolicyManager.adminOverrideAppRule(appCtx, pkg, true, 0, 24);
                                } else if ("dns_auto".equalsIgnoreCase(action)) {
                                    DeviceOwnerController.setPrivateDnsMode(appCtx, "auto", "");
                                } else if ("dns_family".equalsIgnoreCase(action)) {
                                    DeviceOwnerController.setPrivateDnsMode(appCtx, "family", host);
                                } else if ("uninstall".equalsIgnoreCase(action)) {
                                    DeviceOwnerController.releaseProtectionAndUninstall(appCtx, true);
                                } else if ("sync_apps".equalsIgnoreCase(action)) {
                                    syncInstalledAppsOnDemand(appCtx, uid.trim());
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        if (conn != null) try { conn.disconnect(); } catch (Throwable ignored) {}
                    }
                    try { Thread.sleep(15000); } catch (InterruptedException ignored) {}
                }
            }
        }).start();
    }

    private static volatile boolean otaStreamRunning = false;
    private static volatile int lastAttemptedOtaVer = -1;

    public static void startAutoOtaStream(final Context context) {
        if (context == null || otaStreamRunning) return;
        otaStreamRunning = true;
        final Context appCtx = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                while (otaStreamRunning) {
                    java.net.HttpURLConnection conn = null;
                    try {
                        java.net.URL url = new java.net.URL(BASE_PATH + "/app_update_config.json");
                        conn = (java.net.HttpURLConnection) url.openConnection();
                        conn.setRequestProperty("Accept", "text/event-stream");
                        conn.setConnectTimeout(15000);
                        conn.setReadTimeout(0);
                        java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(conn.getInputStream()));
                        String line;
                        while (otaStreamRunning && (line = br.readLine()) != null) {
                            if (line.startsWith("data:")) {
                                String payload = line.substring(5).trim();
                                if (payload.isEmpty() || "null".equals(payload)) continue;
                                org.json.JSONObject wrap = new org.json.JSONObject(payload);
                                org.json.JSONObject data = wrap.optJSONObject("data");
                                if (data == null) continue;
                                if (!data.optBoolean("enabled", true)) continue;
                                int myVer = getRealVersionCode(appCtx);
                                int remoteVer = Math.max(data.optInt("version_code", myVer), data.optInt("latest_version", myVer));
                                String apkUrl = data.optString("apk_url", "");
                                String sha256 = data.optString("sha256", "");
                                if (remoteVer > myVer && remoteVer != lastAttemptedOtaVer && !apkUrl.isEmpty() && DeviceOwnerController.isDeviceOwner(appCtx)) {
                                    lastAttemptedOtaVer = remoteVer;
                                    SilentUpdater.downloadAndInstall(appCtx, apkUrl, sha256, null);
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        if (conn != null) try { conn.disconnect(); } catch (Throwable ignored) {}
                    }
                    try { Thread.sleep(20000); } catch (InterruptedException ignored) {}
                }
            }
        }).start();
    }

    private static long extractTimestampFromId(String id) {
        if (id == null) return 0L;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{10,13})$").matcher(id.trim());
        if (!m.find()) return 0L;
        try {
            long ts = Long.parseLong(m.group(1));
            if (ts > 1000000000L && ts < 10000000000L) ts *= 1000L;
            return ts;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static boolean isCommandFresh(Context ctx, String cmdId) {
        long cmdTs = extractTimestampFromId(cmdId);
        if (cmdTs <= 0L) return true;
        long now = System.currentTimeMillis();
        if (Math.abs(now - cmdTs) > 180000L) return false;
        try {
            if (ctx != null) {
                android.content.pm.PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
                if (pi != null && cmdTs < (pi.firstInstallTime - 5000L)) return false;
            }
        } catch (Throwable ignored) {}
        return true;
    }

    private static void deleteFirebaseNodeAsync(final String fullUrl) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                java.net.HttpURLConnection conn = null;
                try {
                    java.net.URL u = new java.net.URL(fullUrl);
                    conn = (java.net.HttpURLConnection) u.openConnection();
                    conn.setRequestMethod("DELETE");
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(10000);
                    conn.getResponseCode();
                } catch (Throwable ignored) {
                } finally {
                    if (conn != null) try { conn.disconnect(); } catch (Throwable ignored) {}
                }
            }
        }).start();
    }

    private static void syncInstalledAppsOnDemand(final Context ctx, final String uid) {
        if (ctx == null || uid == null || uid.isEmpty()) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                java.net.HttpURLConnection conn = null;
                try {
                    android.content.pm.PackageManager pm = ctx.getPackageManager();
                    java.util.List<android.content.pm.ApplicationInfo> apps = pm.getInstalledApplications(0);
                    org.json.JSONObject out = new org.json.JSONObject();
                    for (android.content.pm.ApplicationInfo ai : apps) {
                        if (ai.packageName == null || ai.packageName.equals(ctx.getPackageName())) continue;
                        boolean isUser = (ai.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0;
                        boolean hasLauncher = pm.getLaunchIntentForPackage(ai.packageName) != null;
                        if (!isUser && !hasLauncher) continue;
                        String enc = ai.packageName.replace(".", "_DOT_");
                        CharSequence lbl = pm.getApplicationLabel(ai);
                        org.json.JSONObject item = new org.json.JSONObject();
                        item.put("name", lbl != null ? lbl.toString() : ai.packageName);
                        item.put("pkg", ai.packageName);
                        out.put(enc, item);
                    }
                    java.net.URL url = new java.net.URL(BASE_PATH + "/users/" + uid + "/installed_apps.json");
                    conn = (java.net.HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("PUT");
                    conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(15000);
                    conn.setDoOutput(true);
                    java.io.OutputStream os = conn.getOutputStream();
                    os.write(out.toString().getBytes("UTF-8"));
                    os.flush();
                    os.close();
                    conn.getResponseCode();
                } catch (Throwable ignored) {
                } finally {
                    if (conn != null) try { conn.disconnect(); } catch (Throwable ignored) {}
                }
            }
        }).start();
    }
}
