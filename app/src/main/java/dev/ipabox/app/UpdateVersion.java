// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import java.util.Locale;

/**
 * Pure version parsing and SemVer + pre-release comparison helper shared by {@link UpdateChecker}
 * and JVM unit tests.
 */
public final class UpdateVersion {
    private UpdateVersion() { }

    public static String stripLeadingV(String s) {
        if (s == null) return "";
        String trimmed = s.trim();
        if (trimmed.startsWith("v") || trimmed.startsWith("V")) {
            return trimmed.substring(1).trim();
        }
        return trimmed;
    }

    /**
     * Extracts the embedded version string from an APK asset filename such as
     * {@code IpaBox-v0.33.1-beta.90.g1a2b3c4-release.apk} or {@code IpaBox-v0.33.0-release.apk}.
     * Returns {@code null} when the filename does not carry a numeric version.
     */
    public static String extractFromApkName(String apkName) {
        if (apkName == null || apkName.isEmpty()) return null;
        String s = apkName.trim();
        String lower = s.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".apk")) return null;
        s = s.substring(0, s.length() - 4);

        if (s.regionMatches(true, 0, "IpaBox-", 0, 7)) {
            s = s.substring(7);
        } else if (s.regionMatches(true, 0, "IpaBox_", 0, 7)) {
            s = s.substring(7);
        }

        String lowerStem = s.toLowerCase(Locale.ROOT);
        if (lowerStem.endsWith("-release")) {
            s = s.substring(0, s.length() - 8);
        } else if (lowerStem.endsWith("-debug")) {
            s = s.substring(0, s.length() - 6);
        } else if (lowerStem.endsWith("-unsigned")) {
            s = s.substring(0, s.length() - 9);
        }

        s = stripLeadingV(s);
        if (s.isEmpty()) return null;
        char first = s.charAt(0);
        if (first < '0' || first > '9') return null;
        return s;
    }

    /**
     * Compares two version strings following SemVer rules:
     * <ul>
     *   <li>Numeric core segments ({@code 0.33.1 > 0.33.0})</li>
     *   <li>Stable beats pre-release of the same core ({@code 0.33.1 > 0.33.1-beta.95.gabc})</li>
     *   <li>Dot-separated pre-release segments compare numerically when both are digits
     *       ({@code 0.33.1-beta.100.gabc > 0.33.1-beta.90.gdef})</li>
     * </ul>
     */
    public static int compare(String a, String b) {
        String va = stripBuildMetadata(stripLeadingV(a));
        String vb = stripBuildMetadata(stripLeadingV(b));
        int dashA = va.indexOf('-');
        int dashB = vb.indexOf('-');
        String coreA = dashA >= 0 ? va.substring(0, dashA) : va;
        String coreB = dashB >= 0 ? vb.substring(0, dashB) : vb;
        String preA = dashA >= 0 ? va.substring(dashA + 1) : "";
        String preB = dashB >= 0 ? vb.substring(dashB + 1) : "";

        String[] partsA = coreA.isEmpty() ? new String[0] : coreA.split("\\.");
        String[] partsB = coreB.isEmpty() ? new String[0] : coreB.split("\\.");
        int max = Math.max(partsA.length, partsB.length);
        for (int i = 0; i < max; i++) {
            int na = parseIntSegment(i < partsA.length ? partsA[i] : "0");
            int nb = parseIntSegment(i < partsB.length ? partsB[i] : "0");
            if (na != nb) return Integer.compare(na, nb);
        }
        if (preA.isEmpty() && preB.isEmpty()) return 0;
        if (preA.isEmpty()) return 1;
        if (preB.isEmpty()) return -1;

        String[] preSegsA = preA.split("\\.");
        String[] preSegsB = preB.split("\\.");
        int preMin = Math.min(preSegsA.length, preSegsB.length);
        for (int i = 0; i < preMin; i++) {
            String sa = preSegsA[i];
            String sb = preSegsB[i];
            boolean numA = isAllDigits(sa);
            boolean numB = isAllDigits(sb);
            if (numA && numB) {
                int cmp = compareDigitStrings(sa, sb);
                if (cmp != 0) return cmp;
            } else if (numA != numB) {
                // SemVer 2.0: numeric identifiers have lower precedence than alphanumeric.
                return numA ? -1 : 1;
            } else {
                int cmp = sa.compareToIgnoreCase(sb);
                if (cmp != 0) return cmp;
            }
        }
        return Integer.compare(preSegsA.length, preSegsB.length);
    }

    private static String stripBuildMetadata(String s) {
        int plus = s.indexOf('+');
        return plus >= 0 ? s.substring(0, plus) : s;
    }

    private static boolean isAllDigits(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < '0' || ch > '9') return false;
        }
        return true;
    }

    private static int compareDigitStrings(String a, String b) {
        int ia = 0;
        int ib = 0;
        while (ia < a.length() - 1 && a.charAt(ia) == '0') ia++;
        while (ib < b.length() - 1 && b.charAt(ib) == '0') ib++;
        int lenA = a.length() - ia;
        int lenB = b.length() - ib;
        if (lenA != lenB) return Integer.compare(lenA, lenB);
        for (int i = 0; i < lenA; i++) {
            char ca = a.charAt(ia + i);
            char cb = b.charAt(ib + i);
            if (ca != cb) return Character.compare(ca, cb);
        }
        return 0;
    }

    private static int parseIntSegment(String s) {
        try {
            return Integer.parseInt(s.replaceAll("[^0-9].*$", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
