// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Per-app diagnostic log recording: while active, each start of iOS passes --log trap,path
 * --only <app,extensions> --guest-env OS_ACTIVITY_DT_MODE=1 to ikernel so os_log output,
 * file lookups, and syscall failures for that app are captured in ikernel.log.
 */
final class RecordLog {
    private static final String PREFS = "record";
    private static final String APP = "app";
    private static final String NAME = "name";
    private static final String PROGRAMS = "programs";
    /** Maximum length accepted by ikernel's char g_log_only[256]. */
    private static final int MAX_PROGRAMS = 255;

    private RecordLog() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String key(Context c, String base) {
        return base + ContainerDevice.current(c).prefsSuffix();
    }

    /** Bundle ID of the app currently being recorded in the active container, or null. */
    static String app(Context c) {
        return prefs(c).getString(key(c, APP), null);
    }

    /** Display name of the app currently being recorded in the active container, or null. */
    static String name(Context c) {
        return prefs(c).getString(key(c, NAME), null);
    }

    /** Comma-separated executable names being recorded in the active container, or null. */
    static String programs(Context c) {
        return prefs(c).getString(key(c, PROGRAMS), null);
    }

    /** Records {@code app} from the next container boot onward. False if no executable is found. */
    static boolean set(Context c, AppRegistry.AppInfo app) {
        if (app == null || app.bundleDir == null) return false;
        String programs = programs(app.bundleDir);
        if (programs.isEmpty()) return false;
        return prefs(c).edit()
                .putString(key(c, APP), app.bundleId)
                .putString(key(c, NAME), app.displayName)
                .putString(key(c, PROGRAMS), programs)
                .commit();
    }

    /** Stops recording for the active container from the next boot onward. */
    static void clear(Context c) {
        prefs(c).edit()
                .remove(key(c, APP))
                .remove(key(c, NAME))
                .remove(key(c, PROGRAMS))
                .commit();
    }

    /** Clears recording state if {@code bundleId} is the currently recorded app. */
    static boolean clearIfMatches(Context c, String bundleId) {
        if (bundleId != null && bundleId.equals(app(c))) {
            clear(c);
            return true;
        }
        return false;
    }

    /** Deletes recorded ikernel logs for the active container. */
    static void deleteRecordedLogs(Context c) {
        File home = Kernel.home(c);
        new File(home, "ikernel.log").delete();
        new File(home, "ikernel.log.prev").delete();
    }

    /** Returns comma-separated executable names for {@code bundleDir} and its .appex extensions. */
    static String programs(File bundleDir) {
        if (bundleDir == null || !bundleDir.isDirectory()) return "";
        Set<String> names = new LinkedHashSet<>();
        File mainBin = IpaPayload.executable(bundleDir);
        if (mainBin != null) names.add(mainBin.getName());
        for (String folder : new String[] {"PlugIns", "Extensions"}) {
            File[] extensions = new File(bundleDir, folder).listFiles((dir, name) -> name.endsWith(".appex"));
            if (extensions == null) continue;
            Arrays.sort(extensions);
            for (File extension : extensions) {
                File binary = IpaPayload.executable(extension);
                if (binary != null) names.add(binary.getName());
            }
        }
        StringBuilder all = new StringBuilder();
        int bytes = 0;
        for (String name : names) {
            if (name == null || name.isEmpty() || name.indexOf(',') >= 0) continue;
            int more = name.getBytes(StandardCharsets.UTF_8).length + (all.length() == 0 ? 0 : 1);
            if (bytes + more > MAX_PROGRAMS) continue;
            if (all.length() > 0) all.append(',');
            all.append(name);
            bytes += more;
        }
        return all.toString();
    }

    /** Returns extra ikernel CLI options when per-app recording is active, or empty list. */
    static List<String> options(Context c) {
        String programs = programs(c);
        if (programs == null || programs.isEmpty()) return Collections.emptyList();
        return Arrays.asList(
                "--log", "trap,path",
                "--only", programs,
                "--guest-env", "OS_ACTIVITY_DT_MODE=1");
    }
}
