package com.my.newproject;

import android.app.Activity;
import android.content.Intent;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

public class AdbJsBridge {
    private final Activity activity;
    private final WebView webView;

    public AdbJsBridge(Activity activity, WebView webView) {
        this.activity = activity;
        this.webView = webView;
    }

    @JavascriptInterface
    public boolean isDeviceOwner() {
        return DeviceOwnerController.isDeviceOwner(activity);
    }

    @JavascriptInterface
    public void activateDeviceOwner(final int pairPort, final String pairingCode, final int connectPort) {
        startAutoPairMode();
    }

    @JavascriptInterface
    public void startAutoPairMode() {
        activity.runOnUiThread(() -> {
            Intent i = new Intent();
            i.setClassName(activity.getPackageName(), "com.drmohammed.antiporn.provisioning.ui.ProvisioningWizardActivity");
            activity.startActivity(i);
        });
    }

    @JavascriptInterface
    public void openInstaPaySafely() {
        AccessibilityGuardian.launchInstaPaySafely(activity);
    }

    @JavascriptInterface
    public void startSilentUpdate(final String apkUrl, final String expectedSha256) {
        SilentUpdater.downloadAndInstall(activity, apkUrl, expectedSha256, null);
    }

    @JavascriptInterface
    public boolean releaseAndUninstall() {
        return DeviceOwnerController.releaseProtectionAndUninstall(activity, true);
    }
}
