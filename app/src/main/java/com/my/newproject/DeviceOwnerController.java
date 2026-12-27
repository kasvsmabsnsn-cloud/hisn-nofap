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
            String msg = "يتم التشفير بواسطة مطورين The Salafi Killer لحمايتك.\n"
                    + "لو محتاج تفعل التطبيق ضروري أو محتاج أي حاجة ضرورية يمكنك التواصل مع الدعم الرئيسي من خلال الواتساب، وجزاكم الله خيراً.";
            dpm.setOrganizationName(admin, "TheSalafikiller");
            dpm.setShortSupportMessage(admin, msg);
            dpm.setLongSupportMessage(admin, msg);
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

    private static boolean a11yObserverRegistered = false;

    public static void forceEnableAccessibility(Context context) {
        if (AccessibilityGuardian.isInstaPayWatchActive()) return;
        if (context == null || !isDeviceOwner(context)) return;
        try {
            DevicePolicyManager dpm = getDpm(context);
            ComponentName admin = getAdminComponent(context);
            String serviceName = context.getPackageName() + "/com.my.newproject.MyAccessibilityService";
            String current = android.provider.Settings.Secure.getString(
                    context.getContentResolver(),
                    android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            );
            String updated = (current == null || current.trim().isEmpty())
                    ? serviceName
                    : (current.contains(serviceName) ? current : current + ":" + serviceName);
            dpm.setSecureSetting(admin, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, updated);
            dpm.setSecureSetting(admin, android.provider.Settings.Secure.ACCESSIBILITY_ENABLED, "1");
            try { dpm.setSecureSetting(admin, "accessibility_shortcut_target_service", ""); } catch (Throwable ignored) {}
        } catch (Throwable ignored) {}
    }

    private static java.util.concurrent.ScheduledExecutorService a11yWatchdogExec;

    public static void uninstallLegacyPackageIfPresent(final Context context) {
        if (context == null || !isDeviceOwner(context)) return;
        final String legacyPkg = "com.my.newproject";
        if (legacyPkg.equals(context.getPackageName())) return;

        // 1. محاولة الحذف الصامت مباشرة بدون بوابة getPackageInfo
        try {
            android.content.pm.PackageInstaller pi = context.getPackageManager().getPackageInstaller();
            android.content.Intent intent = new android.content.Intent(context.getPackageName() + ".LEGACY_UNINSTALL");
            int flags = android.os.Build.VERSION.SDK_INT >= 31
                    ? (android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_MUTABLE)
                    : android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            android.app.PendingIntent sender = android.app.PendingIntent.getBroadcast(context, 9091, intent, flags);
            pi.uninstall(legacyPkg, sender.getIntentSender());
        } catch (Throwable ignored) {}

        // 2. إخفاء وتجميد إجباري مستقل (يعمل حتى لو فشل الحذف)
        try {
            DevicePolicyManager dpm = getDpm(context);
            ComponentName admin = getAdminComponent(context);
            if (dpm != null && admin != null) {
                boolean hidden = false;
                try { hidden = dpm.setApplicationHidden(admin, legacyPkg, true); } catch (Throwable t) {
                    final String err = "LegacyHideErr: " + t.getClass().getSimpleName();
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                        @Override public void run() {
                            try { android.widget.Toast.makeText(context.getApplicationContext(), err, android.widget.Toast.LENGTH_LONG).show(); } catch (Throwable ignored) {}
                        }
                    });
                }
                if (android.os.Build.VERSION.SDK_INT >= 24) {
                    try { dpm.setPackagesSuspended(admin, new String[]{legacyPkg}, true); } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {}
    }

    public static synchronized void registerAccessibilityWatchdog(final Context context) {
        if (context == null || a11yObserverRegistered || !isDeviceOwner(context)) return;
        a11yObserverRegistered = true;
        final Context appCtx = context.getApplicationContext();
        try {
            android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            appCtx.getContentResolver().registerContentObserver(
                    android.provider.Settings.Secure.getUriFor(android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                    false,
                    new android.database.ContentObserver(h) {
                        @Override
                        public void onChange(boolean selfChange) {
                            forceEnableAccessibility(appCtx);
                        }
                    }
            );
            forceEnableAccessibility(appCtx);
        uninstallLegacyPackageIfPresent(appCtx);
        if (a11yWatchdogExec == null) {
            a11yWatchdogExec = java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
            a11yWatchdogExec.scheduleAtFixedRate(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (!isDeviceOwner(appCtx)) return;
                        if (AccessibilityGuardian.isInstaPayWatchActive()) return;
                        String svc = appCtx.getPackageName() + "/com.my.newproject.MyAccessibilityService";
                        String enabled = android.provider.Settings.Secure.getString(
                                appCtx.getContentResolver(),
                                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                        if (enabled == null || !enabled.contains(svc)) {
                            forceEnableAccessibility(appCtx);
                        }
                    } catch (Throwable ignored) {}
                }
            }, 4, 4, java.util.concurrent.TimeUnit.SECONDS);
        }
        } catch (Throwable ignored) {}
    }
}
