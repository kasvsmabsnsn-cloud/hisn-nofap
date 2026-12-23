package com.my.newproject;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.os.UserManager;

public class DeviceOwnerController {
    public static ComponentName getAdminComponent(Context context) {
        return new ComponentName(context.getPackageName(), "com.drmohammed.antiporn.AdminReceiver");
    }

    public static DevicePolicyManager getDpm(Context context) {
        return (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
    }

    public static boolean isDeviceOwner(Context context) {
        DevicePolicyManager dpm = getDpm(context);
        return dpm != null && dpm.isDeviceOwnerApp(context.getPackageName());
    }

    public static boolean applyMaximumProtection(Context context) {
        if (!isDeviceOwner(context)) return false;
        try {
            DevicePolicyManager dpm = getDpm(context);
            ComponentName admin = getAdminComponent(context);
            dpm.setUninstallBlocked(admin, context.getPackageName(), true);
            dpm.addUserRestriction(admin, UserManager.DISALLOW_SAFE_BOOT);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean releaseProtectionAndUninstall(Context context, boolean launchUninstallDialog) {
        if (!isDeviceOwner(context)) return false;
        try {
            DevicePolicyManager dpm = getDpm(context);
            ComponentName admin = getAdminComponent(context);
            dpm.setUninstallBlocked(admin, context.getPackageName(), false);
            dpm.clearUserRestriction(admin, UserManager.DISALLOW_SAFE_BOOT);
            dpm.clearDeviceOwnerApp(context.getPackageName());
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean unlockNetworkAndVpn(Context context) {
        if (!isDeviceOwner(context)) return false;
        try {
            DevicePolicyManager dpm = getDpm(context);
            ComponentName admin = getAdminComponent(context);
            dpm.clearUserRestriction(admin, UserManager.DISALLOW_CONFIG_VPN);
            dpm.setAlwaysOnVpnPackage(admin, null, false);
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_CONFIG_PRIVATE_DNS);
                dpm.setGlobalPrivateDnsModeOpportunistic(admin);
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void applyBrandIdentity(Context context) {
        if (!isDeviceOwner(context)) return;
        try {
            DevicePolicyManager dpm = getDpm(context);
            ComponentName admin = getAdminComponent(context);
            dpm.setOrganizationName(admin, "TheSalafikiller");
            dpm.setShortSupportMessage(admin, "محمي بواسطة TheSalafikiller — لا يمكن تعديل هذا الإعداد أو الفورمات.");
            dpm.setLongSupportMessage(admin, "هذا الجهاز مُدار ومُؤمّن بالكامل بواسطة منظومة TheSalafikiller.");
        } catch (Throwable ignored) {}
    }

    public static boolean setAppSuspended(Context context, String packageName, boolean suspended) {
        if (!isDeviceOwner(context) || packageName == null || packageName.isEmpty()) return false;
        try {
            DevicePolicyManager dpm = getDpm(context);
            ComponentName admin = getAdminComponent(context);
            String[] failed = dpm.setPackagesSuspended(admin, new String[]{packageName}, suspended);
            return failed == null || failed.length == 0;
        } catch (Throwable t) {
            return false;
        }
    }
}
