// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Scans installed user IPA apps (MCM bundle containers) and core system apps from the container root.
 */
final class AppRegistry {
    private static final String MCM_META = ".com.apple.mobile_container_manager.metadata.plist";
    private static final java.util.concurrent.ExecutorService CLEANUP_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "ipabox-uninstall-cleanup");
                t.setDaemon(true);
                return t;
            });
    private static final List<String> PREFERRED_SYSTEM_APPS = Arrays.asList(
            "com.apple.Preferences",
            "com.apple.mobilesafari",
            "com.apple.DocumentsApp",
            "com.apple.mobileslideshow",
            "com.apple.camera",
            "com.apple.mobilenotes",
            "com.apple.mobiletimer",
            "com.apple.calculator",
            "com.apple.mobilecal"
    );
    private static final Set<String> PREFERRED_SYSTEM_SET = new HashSet<>(PREFERRED_SYSTEM_APPS);
    private static final Set<String> HIDDEN_SYSTEM_BUNDLES = new HashSet<>(Arrays.asList(
            "com.apple.springboard",
            "com.apple.PreBoard",
            "com.apple.purplebuddy",
            "com.apple.Diagnostics",
            "com.apple.DiagnosticsService",
            "com.apple.FieldTest",
            "com.apple.WebSheet",
            "com.apple.TrustMe",
            "com.apple.AdSheetPhone",
            "com.apple.InCallService",
            "com.apple.DemoApp",
            "com.apple.iCloud",
            "com.apple.Siri",
            "com.apple.Spotlight",
            "com.apple.CheckerBoard",
            "com.apple.DataActivation",
            "com.apple.ScreenTimeUnlock",
            "com.apple.PrintStatus",
            "com.apple.CoreAuthUI",
            "com.apple.Batteries",
            "com.apple.Family",
            "com.apple.LoginUI",
            "com.apple.SOSBuddy",
            "com.apple.Setup",
            "com.apple.webapp",
            "com.apple.webapp1",
            "com.apple.mobilesms.compose",
            "com.apple.RemoteiCloudQuotaUI",
            "com.apple.carkit.DNDBuddy"
    ));
    private static final Set<String> HIDDEN_INTERNAL_BUNDLES = Collections.singleton("dev.idroid.install");
    private static final Set<String> NON_REMOVABLE_BUNDLES = new HashSet<>(Arrays.asList(
            "com.apple.Preferences",
            "com.apple.mobilesafari",
            "com.apple.springboard",
            "com.apple.mobileslideshow",
            "com.apple.camera",
            "com.apple.mobilephone",
            "com.apple.MobileSMS",
            "com.apple.AppStore"
    ));
    private static final LruCache<String, AppInfo> APP_CACHE = new LruCache<String, AppInfo>(8 << 20) {
        @Override protected int sizeOf(String key, AppInfo info) {
            return 512 + (info.icon == null ? 0 : info.icon.getAllocationByteCount());
        }
    };
    private static final java.util.concurrent.ConcurrentHashMap<String, Integer> ORIENT_MASK_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    static int getCachedOrientMask(String bundleId) {
        if (bundleId == null || bundleId.isEmpty()) return 0;
        Integer v = ORIENT_MASK_CACHE.get(bundleId);
        return v != null ? v : 0;
    }

    static int readOrientMask(AppInfo app, boolean isPad) {
        if (app == null || app.bundleDir == null) return 0;
        File plist = new File(app.bundleDir, "Info.plist");
        if (!plist.isFile()) return 0;
        try {
            Map<String, Object> map = BinaryPlist.parse(plist);
            Object raw = map.get(isPad
                    ? "UISupportedInterfaceOrientations~ipad"
                    : "UISupportedInterfaceOrientations~iphone");
            if (!(raw instanceof List<?>) || ((List<?>) raw).isEmpty()) {
                raw = map.get("UISupportedInterfaceOrientations");
            }
            int mask = 0;
            if (raw instanceof List<?>) {
                for (Object item : (List<?>) raw) {
                    if (!(item instanceof String)) continue;
                    switch (((String) item).trim()) {
                        case "UIInterfaceOrientationPortrait":
                            mask |= (1 << 1);
                            break;
                        case "UIInterfaceOrientationPortraitUpsideDown":
                            mask |= (1 << 2);
                            break;
                        case "UIInterfaceOrientationLandscapeRight":
                            mask |= (1 << 3);
                            break;
                        case "UIInterfaceOrientationLandscapeLeft":
                            mask |= (1 << 4);
                            break;
                        default:
                            break;
                    }
                }
            }
            if (mask != 0 && app.bundleId != null && !app.bundleId.isEmpty()) {
                ORIENT_MASK_CACHE.put(app.bundleId, mask);
            }
            return mask;
        } catch (IOException e) {
            return 0;
        }
    }

    static final class AppInfo {
        final String bundleId;
        final String displayName;
        final String version;
        final File bundleDir;
        final File containerDir;
        final Bitmap icon;
        final boolean system;
        final boolean removable;

        AppInfo(String bundleId, String displayName, String version, File bundleDir, File containerDir,
                Bitmap icon, boolean system, boolean removable) {
            this.bundleId = bundleId;
            this.displayName = displayName;
            this.version = version;
            this.bundleDir = bundleDir;
            this.containerDir = containerDir;
            this.icon = icon;
            this.system = system;
            this.removable = removable;
        }
    }

    private AppRegistry() { }

    static boolean isAppleSystemBundleId(String bundleId) {
        return bundleId != null && bundleId.startsWith("com.apple.");
    }

    static boolean isLaunchableSystemApp(String bundleId, Map<String, Object> map) {
        if (bundleId == null || bundleId.isEmpty()) return false;
        if (PREFERRED_SYSTEM_SET.contains(bundleId)) return true;
        String exec = BinaryPlist.getString(map, "CFBundleExecutable");
        if (exec == null || exec.isEmpty()) return false;
        String pkgType = BinaryPlist.getString(map, "CFBundlePackageType");
        if (pkgType != null && !"APPL".equals(pkgType)) return false;
        if (isPlistTrue(map.get("LSUIElement")) || isPlistTrue(map.get("LSBackgroundOnly"))) return false;
        Object tags = map.get("SBAppTags");
        if (tags instanceof List<?>) {
            for (Object tag : (List<?>) tags) {
                if (tag instanceof String && "hidden".equalsIgnoreCase((String) tag)) {
                    return false;
                }
            }
        }
        if (Boolean.FALSE.equals(map.get("SBIconVisibilityDefaultVisible"))) return false;
        if (HIDDEN_SYSTEM_BUNDLES.contains(bundleId)) return false;
        String lower = bundleId.toLowerCase(Locale.ROOT);
        return !lower.endsWith("viewservice")
                && !lower.endsWith("uiservice")
                && !lower.endsWith("compositionservice")
                && !lower.endsWith("authui")
                && !lower.endsWith("authdialog")
                && !lower.endsWith("extension")
                && !lower.endsWith("widget")
                && !lower.endsWith("service");
    }

    private static boolean isPlistTrue(Object v) {
        return Boolean.TRUE.equals(v) || (v instanceof String && "1".equals(((String) v).trim()));
    }

    private static List<File> bootstrapAppDirs(Context c) {
        File root = new File(Kernel.home(c), "root");
        List<File> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        DaemonClient.BootstrapInfo info = DaemonClient.readLocalBootstrap(root);
        if (info != null && info.isCompleted()) {
            String rel = info.jbroot.startsWith("/") ? info.jbroot.substring(1) : info.jbroot;
            addBootstrapAppDir(new File(new File(root, rel), "Applications"), out, seen);
        }
        File containers = new File(root, "private/var/containers/Bundle/Application");
        File[] dirs = containers.listFiles();
        if (dirs != null) {
            for (File child : dirs) {
                if (child.isDirectory() && child.getName().startsWith(".jbroot-")) {
                    addBootstrapAppDir(new File(child, "Applications"), out, seen);
                }
            }
        }
        addBootstrapAppDir(new File(root, "private/var/jb/Applications"), out, seen);
        return out;
    }

    private static void addBootstrapAppDir(File dir, List<File> out, Set<String> seen) {
        if (dir == null || !dir.isDirectory()) return;
        String key;
        try {
            key = dir.getCanonicalPath();
        } catch (IOException e) {
            key = dir.getAbsolutePath();
        }
        if (seen.add(key)) out.add(dir);
    }

    static List<AppInfo> scanUserApps(Context c) {
        File containers = new File(Kernel.home(c), "root/private/var/containers/Bundle/Application");
        List<AppInfo> apps = new ArrayList<>();
        Set<String> seenBundles = new HashSet<>();
        File[] dirs = containers.listFiles();
        if (dirs != null) {
            for (File containerDir : dirs) {
                if (!containerDir.isDirectory() || containerDir.getName().startsWith(".jbroot-")) continue;
                File[] items = containerDir.listFiles();
                if (items == null) continue;
                for (File item : items) {
                    if (!item.isDirectory() || !item.getName().endsWith(".app")) continue;
                    AppInfo info = readApp(item, containerDir, false, null, false, false, true);
                    if (info != null && !HIDDEN_INTERNAL_BUNDLES.contains(info.bundleId) && seenBundles.add(info.bundleId)) {
                        apps.add(info);
                    }
                }
            }
        }
        for (File appsDir : bootstrapAppDirs(c)) {
            File[] items = appsDir.listFiles();
            if (items == null) continue;
            for (File item : items) {
                if (!item.isDirectory() || !item.getName().endsWith(".app")) continue;
                AppInfo info = readApp(item, item, false, null, false, false, false);
                if (info != null && !HIDDEN_INTERNAL_BUNDLES.contains(info.bundleId) && seenBundles.add(info.bundleId)) {
                    apps.add(info);
                }
            }
        }
        Collections.sort(apps, (a, b) -> a.displayName.compareToIgnoreCase(b.displayName));
        return apps;
    }

    static List<AppInfo> scanSystemApps(Context c) {
        Map<String, AppInfo> byId = new LinkedHashMap<>();
        File sysDir = new File(Kernel.home(c), "root/Applications");
        File[] items = sysDir.listFiles();
        if (items != null) {
            for (File item : items) {
                if (!item.isDirectory() || !item.getName().endsWith(".app")) continue;
                AppInfo info = readApp(item, item, true, null, true, false, false);
                if (info == null) continue;
                String friendly = systemToolLabel(c, info.bundleId, info.displayName);
                byId.putIfAbsent(info.bundleId, new AppInfo(info.bundleId, friendly, info.version,
                        info.bundleDir, info.containerDir, info.icon, true, info.removable));
            }
        }
        File containers = new File(Kernel.home(c), "root/private/var/containers/Bundle/Application");
        File[] dirs = containers.listFiles();
        if (dirs != null) {
            for (File containerDir : dirs) {
                if (!containerDir.isDirectory()) continue;
                File[] containerItems = containerDir.listFiles();
                if (containerItems == null) continue;
                for (File item : containerItems) {
                    if (!item.isDirectory() || !item.getName().endsWith(".app")) continue;
                    AppInfo info = readApp(item, containerDir, true, null, true, true, true);
                    if (info == null) continue;
                    String friendly = systemToolLabel(c, info.bundleId, info.displayName);
                    byId.putIfAbsent(info.bundleId, new AppInfo(info.bundleId, friendly, info.version,
                            info.bundleDir, info.containerDir, info.icon, true, info.removable));
                }
            }
        }
        List<AppInfo> apps = new ArrayList<>(byId.values());
        Collections.sort(apps, (a, b) -> {
            int ia = PREFERRED_SYSTEM_APPS.indexOf(a.bundleId);
            int ib = PREFERRED_SYSTEM_APPS.indexOf(b.bundleId);
            if (ia >= 0 && ib >= 0) return Integer.compare(ia, ib);
            if (ia >= 0) return -1;
            if (ib >= 0) return 1;
            return a.displayName.compareToIgnoreCase(b.displayName);
        });
        return apps;
    }

    /**
     * Checks if a bundleId is installed by reading only CFBundleIdentifier from Info.plist (no icon decoding).
     */
    static boolean isInstalled(Context c, String bundleId) {
        if (bundleId == null || bundleId.isEmpty()) return false;
        File containers = new File(Kernel.home(c), "root/private/var/containers/Bundle/Application");
        File[] dirs = containers.listFiles();
        if (dirs != null) {
            for (File containerDir : dirs) {
                if (!containerDir.isDirectory()) continue;
                File[] items = containerDir.listFiles();
                if (items == null) continue;
                for (File item : items) {
                    if (!item.isDirectory() || !item.getName().endsWith(".app")) continue;
                    if (bundleId.equals(readBundleId(item))) return true;
                }
            }
        }
        for (File appsDir : bootstrapAppDirs(c)) {
            File[] items = appsDir.listFiles();
            if (items == null) continue;
            for (File item : items) {
                if (!item.isDirectory() || !item.getName().endsWith(".app")) continue;
                if (bundleId.equals(readBundleId(item))) return true;
            }
        }
        File sysDir = new File(Kernel.home(c), "root/Applications");
        File[] sysItems = sysDir.listFiles();
        if (sysItems != null) {
            for (File item : sysItems) {
                if (!item.isDirectory() || !item.getName().endsWith(".app")) continue;
                if (bundleId.equals(readBundleId(item))) return true;
            }
        }
        return false;
    }

    /**
     * Finds a single installed user or system app, decoding at most that one app's icon.
     */
    static AppInfo findApp(Context c, String bundleId) {
        if (bundleId == null || bundleId.isEmpty()) return null;
        Set<String> target = Collections.singleton(bundleId);
        boolean appleSystem = isAppleSystemBundleId(bundleId);
        File containers = new File(Kernel.home(c), "root/private/var/containers/Bundle/Application");
        File[] dirs = containers.listFiles();
        if (dirs != null) {
            for (File containerDir : dirs) {
                if (!containerDir.isDirectory()) continue;
                File[] items = containerDir.listFiles();
                if (items == null) continue;
                for (File item : items) {
                    if (!item.isDirectory() || !item.getName().endsWith(".app")) continue;
                    AppInfo info = readApp(item, containerDir, appleSystem, target, false, appleSystem, true);
                    if (info != null) {
                        if (appleSystem) {
                            String friendly = systemToolLabel(c, info.bundleId, info.displayName);
                            return new AppInfo(info.bundleId, friendly, info.version, info.bundleDir,
                                    info.containerDir, info.icon, true, info.removable);
                        }
                        return info;
                    }
                }
            }
        }
        if (!appleSystem) {
            for (File appsDir : bootstrapAppDirs(c)) {
                File[] items = appsDir.listFiles();
                if (items == null) continue;
                for (File item : items) {
                    if (!item.isDirectory() || !item.getName().endsWith(".app")) continue;
                    AppInfo info = readApp(item, item, false, target, false, false, false);
                    if (info != null) return info;
                }
            }
        }
        File sysDir = new File(Kernel.home(c), "root/Applications");
        File[] sysItems = sysDir.listFiles();
        if (sysItems != null) {
            for (File item : sysItems) {
                if (!item.isDirectory() || !item.getName().endsWith(".app")) continue;
                AppInfo info = readApp(item, item, true, target, false, false, false);
                if (info != null) {
                    String friendly = systemToolLabel(c, info.bundleId, info.displayName);
                    return new AppInfo(info.bundleId, friendly, info.version, info.bundleDir,
                            info.containerDir, info.icon, true, info.removable);
                }
            }
        }
        return null;
    }

    private static String systemToolLabel(Context c, String bundleId, String fallback) {
        int resId = 0;
        switch (bundleId) {
            case "com.apple.Preferences": resId = R.string.sys_app_settings; break;
            case "com.apple.mobilesafari": resId = R.string.sys_app_safari; break;
            case "com.apple.DocumentsApp": resId = R.string.sys_app_files; break;
            case "com.apple.mobileslideshow": resId = R.string.sys_app_photos; break;
            case "com.apple.camera": resId = R.string.sys_app_camera; break;
            case "com.apple.mobilenotes": resId = R.string.sys_app_notes; break;
            case "com.apple.mobiletimer": resId = R.string.sys_app_clock; break;
            case "com.apple.calculator": resId = R.string.sys_app_calculator; break;
            case "com.apple.mobilecal": resId = R.string.sys_app_calendar; break;
            case "com.apple.Maps": resId = R.string.sys_app_maps; break;
            case "com.apple.weather": resId = R.string.sys_app_weather; break;
            case "com.apple.Passbook": resId = R.string.sys_app_wallet; break;
            case "com.apple.reminders": resId = R.string.sys_app_reminders; break;
            case "com.apple.Music": resId = R.string.sys_app_music; break;
            case "com.apple.iBooks": resId = R.string.sys_app_books; break;
            case "com.apple.VoiceMemos": resId = R.string.sys_app_voice_memos; break;
            case "com.apple.shortcuts": resId = R.string.sys_app_shortcuts; break;
            case "com.apple.tips": resId = R.string.sys_app_tips; break;
            case "com.apple.stocks": resId = R.string.sys_app_stocks; break;
            case "com.apple.compass": resId = R.string.sys_app_compass; break;
            case "com.apple.measure": resId = R.string.sys_app_measure; break;
            case "com.apple.Translate": resId = R.string.sys_app_translate; break;
            case "com.apple.freeform": resId = R.string.sys_app_freeform; break;
            case "com.apple.journal": resId = R.string.sys_app_journal; break;
            case "com.apple.MobileAddressBook": resId = R.string.sys_app_contacts; break;
            case "com.apple.mobilemail": resId = R.string.sys_app_mail; break;
            case "com.apple.Health": resId = R.string.sys_app_health; break;
            case "com.apple.Fitness": resId = R.string.sys_app_fitness; break;
            case "com.apple.podcasts": resId = R.string.sys_app_podcasts; break;
            case "com.apple.news": resId = R.string.sys_app_news; break;
            case "com.apple.AppStore": resId = R.string.sys_app_appstore; break;
            case "com.apple.MobileSMS": resId = R.string.sys_app_messages; break;
            case "com.apple.facetime": resId = R.string.sys_app_facetime; break;
            case "com.apple.mobilephone": resId = R.string.sys_app_phone; break;
            case "com.apple.Magnifier": resId = R.string.sys_app_magnifier; break;
            case "com.apple.findmy": resId = R.string.sys_app_findmy; break;
            case "com.apple.Home": resId = R.string.sys_app_home; break;
            case "com.apple.Bridge": resId = R.string.sys_app_watch; break;
            case "com.apple.tv": resId = R.string.sys_app_tv; break;
            default: break;
        }
        return resId != 0 ? c.getString(resId) : fallback;
    }

    static File findDataContainer(Context c, String bundleId) {
        if (bundleId == null || bundleId.isEmpty()) return null;
        File dataRoot = new File(Kernel.home(c), "root/private/var/mobile/Containers/Data/Application");
        File[] dirs = dataRoot.listFiles();
        if (dirs == null) return null;
        for (File dir : dirs) {
            if (!dir.isDirectory()) continue;
            File meta = new File(dir, MCM_META);
            if (!meta.isFile()) continue;
            try {
                Map<String, Object> map = BinaryPlist.parse(meta);
                if (bundleId.equals(BinaryPlist.getString(map, "MCMMetadataIdentifier"))) {
                    return dir;
                }
            } catch (IOException | RuntimeException ignored) { }
        }
        return null;
    }

    static long dataSize(Context c, String bundleId) {
        File dataDir = findDataContainer(c, bundleId);
        if (dataDir == null || !dataDir.isDirectory()) return 0L;
        File[] children = dataDir.listFiles();
        if (children == null) return 0L;
        long total = 0L;
        for (File child : children) {
            if (MCM_META.equals(child.getName())) continue;
            total += dirSize(child);
        }
        return total;
    }

    static File moveAsideToTrash(File trashDir, File target, String prefix) {
        if (target == null || !target.exists()) return null;
        if (!trashDir.isDirectory()) trashDir.mkdirs();
        File staged = new File(trashDir, prefix + "-" + System.nanoTime());
        if (target.renameTo(staged)) return staged;
        deleteRecursively(target);
        return null;
    }

    static boolean clearAppData(Context c, String bundleId) {
        Context appCtx = c.getApplicationContext();
        File dataDir = findDataContainer(appCtx, bundleId);
        if (dataDir == null) return true;
        File expectedRoot = new File(Kernel.home(appCtx), "root/private/var/mobile/Containers/Data/Application");
        if (!hasCanonicalParent(dataDir, expectedRoot)) return false;
        File trashDir = Kernel.trash(appCtx);
        List<File> staged = new ArrayList<>();
        File[] children = dataDir.listFiles();
        if (children != null) {
            for (File child : children) {
                if (MCM_META.equals(child.getName())) continue;
                File moved = moveAsideToTrash(trashDir, child, "clear");
                if (moved != null) staged.add(moved);
            }
        }
        for (String sub : new String[] {"Documents", "Library/Caches", "Library/Preferences", "tmp"}) {
            new File(dataDir, sub).mkdirs();
        }
        if (!staged.isEmpty()) {
            CLEANUP_EXECUTOR.execute(() -> {
                for (File item : staged) deleteRecursively(item);
            });
        }
        return true;
    }

    static boolean canUninstall(Context c, AppInfo app) {
        if (app == null || !app.removable || app.bundleId == null || app.bundleId.isEmpty()) return false;
        if (NON_REMOVABLE_BUNDLES.contains(app.bundleId)) return false;
        File bundleRoot = new File(Kernel.home(c), "root/private/var/containers/Bundle/Application");
        return app.containerDir != null && hasCanonicalParent(app.containerDir, bundleRoot);
    }

    static boolean uninstallApp(Context c, AppInfo app) {
        if (!canUninstall(c, app)) return false;
        Context appCtx = c.getApplicationContext();
        boolean hasDaemon = ContainerBridge.hasDirectLaunchDaemon(appCtx);
        boolean running = Kernel.isRunning(appCtx);
        File bundleRoot = new File(Kernel.home(appCtx), "root/private/var/containers/Bundle/Application");
        File dataRoot = new File(Kernel.home(appCtx), "root/private/var/mobile/Containers/Data/Application");
        File trashDir = Kernel.trash(appCtx);

        if (running && !hasDaemon) {
            Kernel.shutdown(appCtx);
        } else if (running && hasDaemon) {
            ContainerBridge.requestTerminate(appCtx, app.bundleId);
        }

        File movedBundle = null;
        if (app.containerDir != null && app.containerDir.exists() && hasCanonicalParent(app.containerDir, bundleRoot)) {
            movedBundle = moveAsideToTrash(trashDir, app.containerDir, "app");
        }
        File dataDir = findDataContainer(appCtx, app.bundleId);
        File movedData = null;
        if (dataDir != null && dataDir.exists() && hasCanonicalParent(dataDir, dataRoot)) {
            movedData = moveAsideToTrash(trashDir, dataDir, "data");
        }

        HomeShortcuts.removeForApp(appCtx, app.bundleId);
        ContainerSettings.removeAppPinState(appCtx, app.bundleId);
        if (RecordLog.clearIfMatches(appCtx, app.bundleId)) {
            RecordLog.deleteRecordedLogs(appCtx);
        }
        APP_CACHE.evictAll();

        final String bundleId = app.bundleId;
        final File stagedBundle = movedBundle;
        final File stagedData = movedData;
        CLEANUP_EXECUTOR.execute(() -> {
            if (stagedBundle != null) deleteRecursively(stagedBundle);
            if (stagedData != null) deleteRecursively(stagedData);
            if (hasDaemon) {
                if (Kernel.isRunning(appCtx)) {
                    boolean queued = ContainerBridge.requestUninstall(appCtx, bundleId);
                    String res = queued ? ContainerBridge.waitForUninstallResult(appCtx, bundleId, 15000L) : null;
                    boolean ok = ContainerBridge.isUninstallOk(res, bundleId);
                    if (!ok) {
                        ContainerBridge.queuePendingUninstall(appCtx, bundleId);
                    }
                    android.util.Log.i("IpaBox", "uninstall " + bundleId
                            + " async cleanup (running=true, res=" + res + ", ok=" + ok + ")");
                } else {
                    ContainerBridge.queuePendingUninstall(appCtx, bundleId);
                    android.util.Log.i("IpaBox", "uninstall " + bundleId
                            + " async cleanup (running=false, queued_pending=true)");
                }
            } else {
                android.util.Log.i("IpaBox", "uninstall " + bundleId + " async cleanup (daemon=false)");
            }
        });
        return true;
    }

    static long clearContainerCache(Context c) {
        long freed = 0L;
        File inbox = new File(Kernel.home(c), "root/private/var/mobile/Media/iDroidInbox");
        File[] inboxFiles = inbox.listFiles();
        if (inboxFiles != null) {
            for (File f : inboxFiles) {
                if (f.getName().endsWith(".part")) {
                    freed += dirSize(f);
                    deleteRecursively(f);
                }
            }
        }
        File home = Kernel.home(c);
        for (String name : new String[] {"gpu-cache", "reims-cache", "shader-cache", "vk-pipeline-cache"}) {
            File cache = new File(home, name);
            if (cache.exists()) {
                freed += dirSize(cache);
                deleteRecursively(cache);
            }
        }
        return freed;
    }

    static final class StorageStats {
        final long runtimeBytes;
        final long appsBytes;
        final long dataBytes;
        final long cacheBytes;

        StorageStats(long runtimeBytes, long appsBytes, long dataBytes, long cacheBytes) {
            this.runtimeBytes = runtimeBytes;
            this.appsBytes = appsBytes;
            this.dataBytes = dataBytes;
            this.cacheBytes = cacheBytes;
        }
    }

    static StorageStats computeStorageStats(Context c) {
        File home = Kernel.home(c);
        File root = new File(home, "root");
        File appsDir = new File(root, "private/var/containers/Bundle/Application");
        File dataDir = new File(root, "private/var/mobile/Containers/Data/Application");
        Set<File> counted = new HashSet<>(Arrays.asList(appsDir, dataDir));
        long apps = dirSize(appsDir);
        long data = dirSize(dataDir);

        long cache = 0L;
        File inbox = new File(root, "private/var/mobile/Media/iDroidInbox");
        File[] inboxFiles = inbox.listFiles();
        if (inboxFiles != null) {
            for (File f : inboxFiles) {
                if (f.getName().endsWith(".part")) {
                    counted.add(f);
                    cache += dirSize(f);
                }
            }
        }
        for (String name : new String[] {"gpu-cache", "reims-cache", "shader-cache", "vk-pipeline-cache", "ikernel.log", "gpu-host.log"}) {
            File f = new File(home, name);
            if (f.exists()) cache += dirSize(f);
        }
        return new StorageStats(dirSize(root, counted), apps, data, cache);
    }

    private static boolean hasCanonicalParent(File child, File expectedParent) {
        try {
            File parent = child.getCanonicalFile().getParentFile();
            return parent != null && parent.equals(expectedParent.getCanonicalFile());
        } catch (IOException e) {
            return false;
        }
    }

    private static long dirSize(File f) {
        return dirSize(f, Collections.emptySet());
    }

    private static long dirSize(File f, Set<File> excluded) {
        if (excluded.contains(f)) return 0L;
        if (f == null || !f.exists() || Files.isSymbolicLink(f.toPath())) return 0L;
        if (f.isFile()) return f.length();
        File[] children = f.listFiles();
        if (children == null) return 0L;
        long total = 0L;
        for (File child : children) total += dirSize(child, excluded);
        return total;
    }

    private static void deleteRecursively(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory() && !Files.isSymbolicLink(f.toPath())) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursively(child);
            }
        }
        f.delete();
    }

    private static String readBundleId(File appDir) {
        File plist = new File(appDir, "Info.plist");
        if (!plist.isFile()) return null;
        try {
            Map<String, Object> map = BinaryPlist.parse(plist);
            return BinaryPlist.getString(map, "CFBundleIdentifier");
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static AppInfo readApp(File appDir, File containerDir, boolean system,
                                   Set<String> allowedBundleIds, boolean requireLaunchableSystem,
                                   boolean requireAppleBundleId, boolean inBundleContainer) {
        File plist = new File(appDir, "Info.plist");
        if (!plist.isFile()) return null;
        String cacheKey = appDir.getPath() + ":" + plist.lastModified() + ":" + plist.length()
                + (system ? ":sys:" : ":usr:") + (inBundleContainer ? ":rm:" : ":nr:")
                + Locale.getDefault().toLanguageTag();
        AppInfo cached = APP_CACHE.get(cacheKey);
        if (cached != null) {
            return allowedBundleIds == null || allowedBundleIds.contains(cached.bundleId) ? cached : null;
        }
        try {
            Map<String, Object> map = BinaryPlist.parse(plist);
            String bundleId = BinaryPlist.getString(map, "CFBundleIdentifier");
            if (bundleId == null || bundleId.isEmpty()) return null;
            if (!system && isAppleSystemBundleId(bundleId)) return null;
            if (requireAppleBundleId && !isAppleSystemBundleId(bundleId)) return null;
            if (requireLaunchableSystem && !isLaunchableSystemApp(bundleId, map)) return null;
            if (allowedBundleIds != null && !allowedBundleIds.contains(bundleId)) return null;
            String displayName = BinaryPlist.getString(map, "CFBundleDisplayName");
            if (displayName == null || displayName.isEmpty()) displayName = BinaryPlist.getString(map, "CFBundleName");
            if (displayName == null || displayName.isEmpty()) displayName = stripSuffix(appDir.getName());
            String version = BinaryPlist.getString(map, "CFBundleShortVersionString");
            if (version == null || version.isEmpty()) version = BinaryPlist.getString(map, "CFBundleVersion");
            if (version == null) version = "";
            Bitmap icon = loadIcon(appDir, BinaryPlist.getIconNames(map));
            boolean removable = inBundleContainer && !NON_REMOVABLE_BUNDLES.contains(bundleId);
            AppInfo info = new AppInfo(bundleId, displayName, version, appDir, containerDir, icon, system, removable);
            APP_CACHE.put(cacheKey, info);
            return info;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static String stripSuffix(String name) {
        return name.endsWith(".app") ? name.substring(0, name.length() - 4) : name;
    }

    static Bitmap loadIcon(File appDir, List<String> prefixes) {
        List<String> lowerPrefixes = new ArrayList<>();
        if (prefixes != null) {
            for (String prefix : prefixes) {
                if (prefix == null || prefix.isEmpty()) continue;
                lowerPrefixes.add(prefix.toLowerCase(Locale.ROOT));
                for (String cand : new String[] {prefix + "@3x.png", prefix + "@2x.png", prefix + ".png", prefix}) {
                    Bitmap b = decodeIconFile(new File(appDir, cand));
                    if (b != null) return b;
                }
            }
        }
        for (String fallback : new String[] {"AppIcon60x60@3x.png", "AppIcon60x60@2x.png", "Icon.png"}) {
            Bitmap b = decodeIconFile(new File(appDir, fallback));
            if (b != null) return b;
        }
        File[] files = appDir.listFiles();
        if (files == null) return null;
        List<File> matches = new ArrayList<>();
        for (File f : files) {
            if (!f.isFile()) continue;
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (!n.endsWith(".png")) continue;
            if (n.contains("launch") || n.contains("default")) continue;
            boolean matched = n.startsWith("appicon") || n.startsWith("icon");
            if (!matched) {
                for (String lp : lowerPrefixes) {
                    if (n.startsWith(lp)) {
                        matched = true;
                        break;
                    }
                }
            }
            if (matched) matches.add(f);
        }
        Collections.sort(matches, (a, b) -> {
            int r = Integer.compare(iconRank(b.getName()), iconRank(a.getName()));
            return r != 0 ? r : Long.compare(b.length(), a.length());
        });
        for (File f : matches) {
            Bitmap b = decodeIconFile(f);
            if (b != null) return b;
        }
        return null;
    }

    private static int iconRank(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.contains("@3x")) return 3;
        if (n.contains("@2x")) return 2;
        return 1;
    }

    private static Bitmap decodeIconFile(File f) {
        if (!f.isFile()) return null;
        try {
            return decodeIconBytes(ApplePng.readBytes(f));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    static Bitmap decodeIconBytes(byte[] raw) {
        if (raw == null || raw.length == 0) return null;
        try {
            ApplePng.DecodedPixels decoded = ApplePng.decodeCgbi(raw);
            if (decoded != null) {
                return Bitmap.createBitmap(decoded.argb, decoded.width, decoded.height, Bitmap.Config.ARGB_8888);
            }
            return BitmapFactory.decodeByteArray(raw, 0, raw.length);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
