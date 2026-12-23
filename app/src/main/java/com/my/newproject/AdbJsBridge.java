package com.my.newproject;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.Toast;
import com.drmohammed.antiporn.provisioning.engine.WirelessAdbFlowMode;
import com.drmohammed.antiporn.provisioning.service.AdbPairingNotificationService;
import com.drmohammed.antiporn.provisioning.engine.ProvisioningAckStore;

public class AdbJsBridge {
    private final Activity activity;
    private final WebView webView;

    public AdbJsBridge(Activity activity, WebView webView) {
        this.activity = activity;
        this.webView = webView;
        DeviceOwnerController.unlockNetworkAndVpn(activity);
        DeviceOwnerController.applyBrandIdentity(activity);
        AccessibilityGuardian.setAccessibilityEnabled(activity, true);
    }

    @JavascriptInterface
    public boolean isDeviceOwner() {
        return DeviceOwnerController.isDeviceOwner(activity);
    }

    @JavascriptInterface
    public void startAutoPairMode() {
        activity.runOnUiThread(() -> {
            try {
                if (Build.VERSION.SDK_INT >= 33 &&
                    activity.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                    activity.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 9001);
                    Toast.makeText(activity, "اسمح بالإشعارات أولاً ثم اضغط تفعيل مرة أخرى", Toast.LENGTH_LONG).show();
                    return;
                }
                ProvisioningAckStore.INSTANCE.recordAck(activity, SystemClock.elapsedRealtime());
                AdbPairingNotificationService.Companion.start(activity, WirelessAdbFlowMode.DEVICE_OWNER_PROVISIONING, false);
                Toast.makeText(activity, "تم تشغيل رادار الاقتران — افتح تصحيح الأخطاء اللاسلكي وأدخل الكود في الإشعار", Toast.LENGTH_LONG).show();
                try {
                    Intent dev = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
                    dev.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    activity.startActivity(dev);
                } catch (Throwable ignored) {
                    Intent st = new Intent(Settings.ACTION_SETTINGS);
                    st.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    activity.startActivity(st);
                }
            } catch (Throwable t) {
                Toast.makeText(activity, "تعذّر تشغيل الاقتران الخلفي: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    @JavascriptInterface
    public void openInstaPaySafely() {
        AccessibilityGuardian.launchInstaPaySafely(activity);
    }

    @JavascriptInterface
    public boolean suspendApp(String packageName, boolean suspended) {
        return DeviceOwnerController.setAppSuspended(activity, packageName, suspended);
    }
}
