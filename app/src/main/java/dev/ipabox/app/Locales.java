// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.app.UiModeManager;
import android.content.Context;
import android.content.res.Configuration;
import android.os.LocaleList;
import android.text.format.DateFormat;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * This device's languages, region, clock format, appearance and text size, motion
 * and bold text settings for iOS, before each boot: `fwprep locale` writes the ones
 * Android has changed since it last wrote them, so a choice made in iOS's own Settings
 * stays until Android's changes. Without it iOS runs on UTC, in US English.
 */
final class Locales {
    private static final String TAG = "IpaBox";

    private Locales() { }

    static void apply(Context c, File root) {
        File fwprep = new File(c.getApplicationInfo().nativeLibraryDir, "libfwprep.so");
        if (!fwprep.exists()) return;
        List<String> cmd = new ArrayList<>();
        cmd.add(fwprep.getPath());
        cmd.add("locale");
        cmd.add("-root");
        cmd.add(root.getPath());
        // The region and format locale is the first of the user's languages: Locale.getDefault()
        // can be a later one, the first this app has resources for.
        LocaleList all = LocaleList.getDefault();
        Locale l = all.isEmpty() ? Locale.getDefault() : all.get(0);
        cmd.add("-locale");
        cmd.add(iosLocale(l));
        StringBuilder langs = new StringBuilder();
        for (int i = 0; i < all.size(); i++) {
            if (i > 0) langs.append(',');
            langs.append(all.get(i).toLanguageTag());
        }
        if (langs.length() > 0) {
            cmd.add("-languages");
            cmd.add(langs.toString());
        }
        {  // a keyboard for each of Android's languages
            StringBuilder kbs = new StringBuilder();
            for (int i = 0; i < all.size(); i++) {
                Locale k = all.get(i);
                String lang = k.getLanguage(), region = k.getCountry();
                if (!lang.matches("[a-z]{2,3}") || !region.matches("[A-Z]{2}") || !SIMPLE_KEYBOARDS.contains(lang)) continue;
                if (kbs.length() > 0) kbs.append(',');
                kbs.append(lang).append('_').append(region);
            }
            if (kbs.length() > 0) {
                cmd.add("-keyboards");
                cmd.add(kbs.toString());
            }
        }
        cmd.add("-hour24");
        cmd.add(DateFormat.is24HourFormat(c) ? "yes" : "no");
        cmd.add("-dark");
        UiModeManager uiMode = c.getSystemService(UiModeManager.class);
        switch (uiMode != null ? uiMode.getNightMode() : UiModeManager.MODE_NIGHT_AUTO) {
            case UiModeManager.MODE_NIGHT_YES: cmd.add("yes"); break;
            case UiModeManager.MODE_NIGHT_NO: cmd.add("no"); break;
            default: cmd.add("auto"); break;
        }
        accessibility(c, cmd);
        try {
            Pin.wrap(cmd);
            Process p = new ProcessBuilder(cmd)
                    .redirectErrorStream(true)
                    .redirectOutput(new File(root.getParentFile(), "fwprep-locale.log"))
                    .start();
            if (!BootWait.exited(p, 15)) p.destroy();
            else if (p.exitValue() != 0) Log.w(TAG, "fwprep locale failed (files/fwprep-locale.log)");
        } catch (IOException e) {
            Log.w(TAG, "cannot hand Android's locale to iOS", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Returns "yes"/"no" when fwprep locale should update Reduce Transparency, or null when unchanged
     * (never writing a first "no" over an opt-in made inside iOS Settings).
     */
    static String reduceTransparencyArg(boolean enable, String lastStamp) {
        String want = enable ? "yes" : "no";
        if (want.equals(lastStamp) || (!enable && !"yes".equals(lastStamp))) return null;
        return want;
    }

    private static volatile String cachedLocaleFwprepKey;
    private static volatile boolean cachedLocaleSupportsRT;

    private static synchronized boolean fwprepLocaleSupportsReduceTransparency(File fwprep) {
        String key = fwprep.getPath() + ":" + fwprep.length() + ":" + fwprep.lastModified();
        if (key.equals(cachedLocaleFwprepKey)) return cachedLocaleSupportsRT;
        boolean supported = false;
        try {
            Process p = new ProcessBuilder(Pin.wrap(fwprep.getPath(), "locale", "-h"))
                    .redirectErrorStream(true)
                    .start();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            try (java.io.InputStream in = p.getInputStream()) {
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            }
            if (!BootWait.exited(p, 5)) p.destroy();
            supported = out.toString(java.nio.charset.StandardCharsets.UTF_8.name())
                    .contains("  -reducetransparency");
        } catch (IOException ignored) {
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        cachedLocaleFwprepKey = key;
        cachedLocaleSupportsRT = supported;
        return supported;
    }

    /**
     * Enables iOS Reduce Transparency on CPU compositing or Lite Mode to eliminate heavy backdrop
     * blur passes and offscreen blur memory; undoes only our own toggle when disabled.
     */
    static void reduceTransparency(Context c, File root, boolean enable) {
        File fwprep = new File(c.getApplicationInfo().nativeLibraryDir, "libfwprep.so");
        if (!fwprep.exists()) return;
        String last = "";
        try {
            byte[] raw = java.nio.file.Files.readAllBytes(new File(root, "private/var/idroid/locale.json").toPath());
            last = new org.json.JSONObject(new String(raw, java.nio.charset.StandardCharsets.UTF_8))
                    .optString("reducetransparency", "");
        } catch (IOException | org.json.JSONException ignored) {
        }
        String want = reduceTransparencyArg(enable, last);
        if (want == null || !fwprepLocaleSupportsReduceTransparency(fwprep)) return;
        List<String> cmd = new ArrayList<>();
        cmd.add(fwprep.getPath());
        cmd.add("locale");
        cmd.add("-root");
        cmd.add(root.getPath());
        cmd.add("-reducetransparency");
        cmd.add(want);
        Process p = null;
        try {
            Pin.wrap(cmd);
            p = new ProcessBuilder(cmd)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(new File(root.getParentFile(), "fwprep-locale.log")))
                    .start();
            if (GuestFiles.awaitHelper(p, 15, "fwprep locale timed out") && p.exitValue() != 0)
                Log.w(TAG, "fwprep locale -reducetransparency failed (files/fwprep-locale.log)");
        } catch (IOException e) {
            Log.w(TAG, "cannot set Reduce Transparency", e);
        } finally {
            if (p != null) {
                try { p.getInputStream().close(); } catch (IOException ignored) { }
                try { p.getOutputStream().close(); } catch (IOException ignored) { }
                try { p.getErrorStream().close(); } catch (IOException ignored) { }
            }
        }
    }

    /**
     * Android's font size, "Remove animations" (or animations scaled to off) and bold text, as
     * iOS's Text Size, Reduce Motion and Bold Text.
     */
    private static void accessibility(Context c, List<String> cmd) {
        cmd.add("-textsize");
        cmd.add(textSize(c.getResources().getConfiguration().fontScale));
        cmd.add("-reducemotion");
        cmd.add("yes");
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            int weight = c.getResources().getConfiguration().fontWeightAdjustment;
            if (weight != Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED) {
                cmd.add("-boldtext");
                cmd.add(weight > 0 ? "yes" : "no");
            }
        }
    }

    /** Android's font scale (0.85 to 2.0) as the nearest of iOS's content size categories. */
    static String textSize(float scale) {
        String size;
        if (scale < 0.9f) size = "S";
        else if (scale < 1.07f) size = "L";  // iOS's default
        else if (scale < 1.22f) size = "XL";
        else if (scale < 1.4f) size = "XXL";
        else if (scale < 1.65f) size = "XXXL";
        else if (scale < 1.9f) size = "AccessibilityM";
        else size = "AccessibilityL";
        return "UICTContentSizeCategory" + size;
    }

    /**
     * Languages whose iOS keyboard is named by language and region alone (de_DE); others (such
     * as Chinese and Japanese, whose input modes name a method too) are left to iOS's Settings.
     */
    private static final java.util.Set<String> SIMPLE_KEYBOARDS = new java.util.HashSet<>(java.util.Arrays.asList(
            "en", "de", "fr", "es", "it", "pt", "nl", "sv", "da", "nb", "fi", "pl", "cs", "sk", "hu", "ro",
            "tr", "ru", "uk", "el", "hr", "ca", "id", "ms", "vi"));

    /**
     * ISO 639 code for iOS: older Android/JDK runtimes return legacy "in", "iw", and "ji"
     * for Indonesian, Hebrew, and Yiddish.
     */
    static String iosLang(Locale l) {
        String lang = l.getLanguage();
        switch (lang) {
            case "in": return "id";
            case "iw": return "he";
            case "ji": return "yi";
            default: return lang;
        }
    }

    /** iOS's AppleLocale: language, script, region as en_US or zh-Hans_CN. */
    static String iosLocale(Locale l) {
        String lang = iosLang(l);
        String s = lang.isEmpty() ? "en" : lang;
        if (!l.getScript().isEmpty()) s += "-" + l.getScript();
        if (!l.getCountry().isEmpty()) s += "_" + l.getCountry();
        return s;
    }
}
