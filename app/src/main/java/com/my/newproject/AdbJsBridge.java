package com.my.newproject;

import android.app.Activity;
import android.content.Intent;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.Toast;
import com.drmohammed.antiporn.provisioning.ui.ProvisioningWizardActivity;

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
    public void startAutoPairMode() {
        activity.runOnUiThread(() -> {
            try {
                Intent i = new Intent(activity, ProvisioningWizardActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
                activity.startActivity(i);
            } catch (Throwable t) {
                Toast.makeText(activity, "تعذّر فتح معالج التفعيل", Toast.LENGTH_SHORT).show();
            }
        });
    }

    @JavascriptInterface
    public void openInstaPaySafely() {
        AccessibilityGuardian.launchInstaPaySafely(activity);
    }
}
