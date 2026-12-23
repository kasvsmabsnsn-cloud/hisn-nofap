package com.my.newproject;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.UserManager;
import java.util.Collections;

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
            String pkg = context.getPackageName();

            dpm.setUninstallBlocked(admin, pkg, true);
            dpm.addUserRestriction(admin, UserManager.DISALLOW_SAFE_BOOT);
            dpm.addUserRestriction(admin, UserManager.DISALLOW_FACTORY_RESET);
            dpm.addUserRestriction(admin, UserManager.DISALLOW_ADD_USER);
            if (Build.VERSION.SDK_INT >= 28) {
                dpm.addUserRestriction(admin, UserManager.DISALLOW_USER_SWITCH);
            }
            if (Build.VERSION.SDK_INT >= 30) {
                dpm.setUserControlDisabledPackages(admin, Collections.singletonList(pkg));
            }
            grantAllRuntimePermissions(context);
            applyBrandIdentity(context);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void grantAllRuntimePermissions(Context context) {
        if (!isDeviceOwner(context)) return;
        try {
            DevicePolicyManager dpm = getDpm(context);
            ComponentName admin = getAdminComponent(context);
            String pkg = context.getPackageName();
            if (Build.VERSION.SDK_INT >= 33) {
                dpm.setPermissionGrantState(admin, pkg, "android.permission.POST_NOTIFICATIONS",
                        DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED);
            }
        } catch (Throwable ignored) {}
    }

    public static boolean setPrivateDnsMode(Context context, String mode, String host) {
        if (!isDeviceOwner(context) || Build.VERSION.SDK_INT < 29) return false;
        try {
            DevicePolicyManager dpm = getDpm(context);
            ComponentName admin = getAdminComponent(context);
            if ("family".equalsIgnoreCase(mode) || "hostname".equalsIgnoreCase(mode)) {
                String dnsHost = (host != null && !host.trim().isEmpty()) ? host.trim() : "family.adguard-dns.com";
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_CONFIG_PRIVATE_DNS);
                int res = dpm.setGlobalPrivateDnsModeSpecifiedHost(admin, dnsHost);
                dpm.addUserRestriction(admin, UserManager.DISALLOW_CONFIG_PRIVATE_DNS);
                return res == DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR;
            } else {
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_CONFIG_PRIVATE_DNS);
                dpm.setGlobalPrivateDnsModeOpportunistic(admin);
                return true;
            }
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
            if (Build.VERSION.SDK_INT >= 29) {
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_CONFIG_PRIVATE_DNS);
                dpm.setGlobalPrivateDnsModeOpportunistic(admin);
            }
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
            String pkg = context.getPackageName();

            if (Build.VERSION.SDK_INT >= 30) {
                dpm.setUserControlDisabledPackages(admin, Collections.emptyList());
            }
            dpm.setUninstallBlocked(admin, pkg, false);
            dpm.clearUserRestriction(admin, UserManager.DISALLOW_SAFE_BOOT);
            dpm.clearUserRestriction(admin, UserManager.DISALLOW_FACTORY_RESET);
            dpm.clearUserRestriction(admin, UserManager.DISALLOW_ADD_USER);
            if (Build.VERSION.SDK_INT >= 28) {
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_USER_SWITCH);
            }
            dpm.clearUserRestriction(admin, UserManager.DISALLOW_CONFIG_VPN);
            dpm.setAlwaysOnVpnPackage(admin, null, false);
            if (Build.VERSION.SDK_INT >= 29) {
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_CONFIG_PRIVATE_DNS);
                dpm.setGlobalPrivateDnsModeOpportunistic(admin);
            }
            dpm.clearDeviceOwnerApp(pkg);

            if (launchUninstallDialog) {
                Intent i = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(i);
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
            dpm.setShortSupportMessage(admin, "يتم التشفير بواسطة مطورين The Salafi Killer لحمايتك.
لو محتاج تفعل التطبيق ضروري أو محتاج أي حاجة ضرورية يمكنك التواصل مع الدعم الرئيسي من خلال الواتساب، وجزاكم الله خيراً.");
            dpm.setLongSupportMessage(admin, "يتم التشفير بواسطة مطورين The Salafi Killer لحمايتك.

لو محتاج تفعل التطبيق ضروري أو محتاج أي حاجة ضرورية يمكنك التواصل مع الدعم الرئيسي من خلال الواتساب، وجزاكم الله خيراً.");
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
