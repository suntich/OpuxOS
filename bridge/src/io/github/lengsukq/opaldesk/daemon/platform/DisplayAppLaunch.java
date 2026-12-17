package io.github.lengsukq.opaldesk.daemon.platform;

import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig.PackagePolicy;
import java.util.Map;

/** Launcher resolution and guarded workspace replay. */
final class DisplayAppLaunch {
    private DisplayAppLaunch() {}

    static boolean launchReplayApp(AndroidDisplayDriver driver, String pkg, String cls, int userId, int displayId, boolean independent,
            Map<Integer, Integer> ownedTasks, java.util.function.BooleanSupplier current) {
        AndroidServices services = driver.services;
        TaskApiAdapter taskApi = driver.taskApi;
        if (displayId <= 0 || services.context == null || PackagePolicy.isBlockedWindowPkg(pkg)
                || userId < 0 || !independent && !ownedTasks.isEmpty()) return false;
        ComponentName launcher = services.resolveLaunchComponentForUser(pkg, userId);
        if (launcher == null || !pkg.equals(launcher.getPackageName())
                || !cls.isEmpty() && !cls.equals(launcher.getClassName())) return false;
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg);
        android.content.pm.ActivityInfo matched = null;
        for (android.content.pm.ResolveInfo item : services.queryIntentActivitiesForUser(intent, userId)) {
            android.content.pm.ActivityInfo info = item == null ? null : item.activityInfo;
            if (info != null && pkg.equals(info.packageName) && launcher.getClassName().equals(info.name)) {
                matched = info;
                break;
            }
        }
        if (matched == null || !matched.exported || !matched.enabled || matched.applicationInfo == null
                || !matched.applicationInfo.enabled || matched.applicationInfo.uid < 0 ||
                (matched.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SUSPENDED) != 0) return false;
        android.os.UserHandle profile = android.os.UserHandle.getUserHandleForUid(matched.applicationInfo.uid);
        android.os.UserManager users = services.context.getSystemService(android.os.UserManager.class);
        if (matched.applicationInfo.uid / UserProfileAppPolicy.PER_USER_UID_RANGE != userId || users == null || !users.isUserUnlocked(profile)
                || userId > 0 && users.isQuietModeEnabled(profile)) return false;
        // A launch mode which forces reuse can silently move another task despite MULTIPLE_TASK.
        if (!DisplayResize.canCreateSeparateTask(matched)) return false;
        intent.setPackage(null).setComponent(launcher)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        Bundle opts = TaskApiAdapter.makeFullscreenLaunchOptions(displayId).toBundle();
        if (!taskApi.replayConflictFree(pkg, userId, ownedTasks) || !current.getAsBoolean()) return false;
        if (!services.startActivityAsShellForUser(intent, opts, userId)) return false;
        int task = driver.findReplayVisibleTask(displayId, pkg, userId, -1);
        if (task > 0) driver.reconcileTaskLocalInset(displayId, task);
        return true;
    }

    static final class ResolvedLaunchIntent {
        final Intent intent;
        final boolean isExplicitSubActivity;

        ResolvedLaunchIntent(Intent intent, boolean isExplicitSubActivity) {
            this.intent = intent;
            this.isExplicitSubActivity = isExplicitSubActivity;
        }
    }

    static ResolvedLaunchIntent resolveLaunchIntentInfo(AndroidServices services, String pkg, String cls, int userId) {
        if (services.context == null || !PackagePolicy.isValidPackageName(pkg)) return null;
        int safeUserId = Math.max(0, userId);
        ComponentName launcherComp = services.resolveLaunchComponentForUser(pkg, safeUserId);
        Intent launcher = (launcherComp != null)
                ? new Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_LAUNCHER)
                        .setComponent(launcherComp)
                : services.context.getPackageManager().getLaunchIntentForPackage(pkg);
        if (cls != null && PackagePolicy.isValidClassName(cls)) {
            boolean isMainLauncher = launcherComp != null && cls.equals(launcherComp.getClassName());
            Intent explicit = isMainLauncher
                    ? new Intent(Intent.ACTION_MAIN)
                            .addCategory(Intent.CATEGORY_LAUNCHER)
                            .setComponent(new ComponentName(pkg, cls))
                    : new Intent(Intent.ACTION_MAIN)
                            .setComponent(new ComponentName(pkg, cls));
            if (services.canResolveActivityForUser(explicit, safeUserId)) {
                return new ResolvedLaunchIntent(explicit, !isMainLauncher);
            }
            if (safeUserId > 0) {
                // Allow explicit component launch in secondary profile even if ROM hides queryIntentActivities.
                return new ResolvedLaunchIntent(
                        new Intent(Intent.ACTION_MAIN)
                                .addCategory(Intent.CATEGORY_LAUNCHER)
                                .setComponent(new ComponentName(pkg, cls)),
                        false);
            }
        }
        return (launcher != null) ? new ResolvedLaunchIntent(launcher, false) : null;
    }
}
