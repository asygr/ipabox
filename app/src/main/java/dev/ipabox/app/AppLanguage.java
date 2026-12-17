// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.app.Activity;
import android.app.LocaleManager;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;
import android.os.LocaleList;
import androidx.annotation.RequiresApi;
import java.util.Locale;

/**
 * In-app UI language helper: uses Android 13+ LocaleManager per-app locales
 * and falls back to ConfigurationContext wrapping on Android 8–12.
 */
public final class AppLanguage {
    static volatile int generation = 0;

    private AppLanguage() { }

    public static int current(Context c) {
        if (Build.VERSION.SDK_INT >= 33) {
            return currentApi33(c);
        }
        return ContainerSettings.getAppLanguage(c);
    }

    public static void apply(Activity activity, int mode) {
        ContainerSettings.setAppLanguage(activity.getApplicationContext(), mode);
        if (Build.VERSION.SDK_INT >= 33) {
            applyApi33(activity, mode);
            return;
        }
        generation++;
        activity.recreate();
    }

    public static Context wrap(Context base) {
        if (Build.VERSION.SDK_INT >= 33) {
            return base;
        }
        int mode = ContainerSettings.getAppLanguage(base);
        if (mode == ContainerSettings.LANG_SYSTEM) {
            return base;
        }
        Locale target = (mode == ContainerSettings.LANG_ZH) ? Locale.SIMPLIFIED_CHINESE : Locale.ENGLISH;
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.setLocales(new LocaleList(target));
        return base.createConfigurationContext(config);
    }

    @RequiresApi(33)
    private static int currentApi33(Context c) {
        LocaleManager lm = c.getSystemService(LocaleManager.class);
        if (lm == null) return ContainerSettings.LANG_SYSTEM;
        LocaleList locales = lm.getApplicationLocales();
        if (locales.isEmpty()) return ContainerSettings.LANG_SYSTEM;
        Locale first = locales.get(0);
        if (first != null && "zh".equalsIgnoreCase(first.getLanguage())) {
            return ContainerSettings.LANG_ZH;
        }
        return ContainerSettings.LANG_EN;
    }

    @RequiresApi(33)
    private static void applyApi33(Context c, int mode) {
        LocaleManager lm = c.getSystemService(LocaleManager.class);
        if (lm == null) return;
        LocaleList next = switch (mode) {
            case ContainerSettings.LANG_ZH -> LocaleList.forLanguageTags("zh-CN");
            case ContainerSettings.LANG_EN -> LocaleList.forLanguageTags("en");
            default -> LocaleList.getEmptyLocaleList();
        };
        lm.setApplicationLocales(next);
    }
}
