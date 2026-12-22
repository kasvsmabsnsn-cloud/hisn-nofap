package com.my.newproject;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

public class SilentUpdater {

    public interface UpdateCallback {
        void onStatus(String msg);
        void onError(String err);
    }

    public static void downloadAndInstall(final Context ctx, final String apkUrl, final String expectedSha256, final UpdateCallback cb) {
        if (!DeviceOwnerController.isDeviceOwner(ctx)) {
            if (cb != null) cb.onError("التحديث الصامت يتطلب صلاحية Device Owner");
            return;
        }
        if (apkUrl == null || !apkUrl.startsWith("https://")) {
            if (cb != null) cb.onError("يجب أن يكون رابط التحديث HTTPS فقط");
            return;
        }

        new Thread(new Runnable() {
            @Override
            public void run() {
                File apkFile = new File(ctx.getCacheDir(), "update_pending.apk");
                try {
                    if (cb != null) cb.onStatus("جاري تحميل التحديث...");
                    HttpURLConnection conn = (HttpURLConnection) new URL(apkUrl).openConnection();
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(30000);
                    conn.connect();

                    InputStream in = conn.getInputStream();
                    FileOutputStream out = new FileOutputStream(apkFile);
                    MessageDigest digest = MessageDigest.getInstance("SHA-256");

                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = in.read(buf)) != -1) {
                        out.write(buf, 0, len);
                        digest.update(buf, 0, len);
                    }
                    out.flush();
                    out.close();
                    in.close();

                    // التحقق الإجباري من SHA-256 لو تم تمريره
                    if (expectedSha256 != null && !expectedSha256.trim().isEmpty()) {
                        String actualHash = bytesToHex(digest.digest());
                        if (!actualHash.equalsIgnoreCase(expectedSha256.trim())) {
                            apkFile.delete();
                            if (cb != null) cb.onError("فشل التحقق الأمني SHA-256! تم إلغاء التحديث.");
                            return;
                        }
                    }

                    if (cb != null) cb.onStatus("جاري التثبيت الصامت...");
                    installSilently(ctx, apkFile);
                } catch (Exception e) {
                    if (apkFile.exists()) apkFile.delete();
                    if (cb != null) cb.onError("خطأ التحديث: " + e.getMessage());
                }
            }
        }).start();
    }

    private static void installSilently(Context ctx, File apkFile) throws Exception {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return;

        PackageInstaller installer = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        int sessionId = installer.createSession(params);
        PackageInstaller.Session session = installer.openSession(sessionId);

        OutputStream out = session.openWrite("TheSalafikillerUpdate", 0, apkFile.length());
        FileInputStream in = new FileInputStream(apkFile);
        byte[] buf = new byte[8192];
        int len;
        while ((len = in.read(buf)) != -1) {
            out.write(buf, 0, len);
        }
        session.fsync(out);
        in.close();
        out.close();

        Intent intent = new Intent(ctx, ctx.getClass());
        int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE
                : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent pi = PendingIntent.getBroadcast(ctx, sessionId, intent, flags);
        session.commit(pi.getIntentSender());
        session.close();
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
