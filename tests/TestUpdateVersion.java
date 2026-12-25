// SPDX-License-Identifier: GPL-3.0-or-later

import dev.ipabox.app.UpdateVersion;

public final class TestUpdateVersion {
    public static void main(String[] args) {
        assertEq("0.33.0", UpdateVersion.extractFromApkName("IpaBox-v0.33.0-release.apk"), "stable apk");
        assertEq(
                "0.33.1-beta.90.g1a2b3c4",
                UpdateVersion.extractFromApkName("IpaBox-v0.33.1-beta.90.g1a2b3c4-release.apk"),
                "beta apk");
        assertTrue(UpdateVersion.extractFromApkName("IpaBox-beta.apk") == null, "non-numeric beta name");

        // Stable vs older stable
        assertTrue(UpdateVersion.compare("v0.33.1", "0.33.0") > 0, "0.33.1 > 0.33.0");
        assertTrue(UpdateVersion.compare("0.33.0", "v0.33.0") == 0, "0.33.0 == v0.33.0");

        // Beta of next patch > previous stable
        assertTrue(
                UpdateVersion.compare("0.33.1-beta.90.g1a2b3c4", "0.33.0") > 0,
                "0.33.1-beta.90 > 0.33.0");

        // Numeric commit counter comparison (100 > 90, not lexicographic '1' < '9')
        assertTrue(
                UpdateVersion.compare("0.33.1-beta.100.gaaaaaaa", "0.33.1-beta.90.gzzzzzzz") > 0,
                "beta.100 > beta.90");
        assertTrue(
                UpdateVersion.compare("0.33.1-beta.91.g1234567", "0.33.1-beta.90.g1234567") > 0,
                "beta.91 > beta.90");

        // Formal release supersedes pre-release of the same core version
        assertTrue(
                UpdateVersion.compare("0.33.1", "0.33.1-beta.120.g1a2b3c4") > 0,
                "0.33.1 stable > 0.33.1-beta.120");
        assertTrue(
                UpdateVersion.compare("0.33.1-beta.120.g1a2b3c4", "0.33.1") < 0,
                "0.33.1-beta.120 < 0.33.1 stable");

        System.out.println("PASS: TestUpdateVersion (stable/beta comparison & APK version extraction)");
    }

    private static void assertEq(String expected, String actual, String label) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(label + ": expected '" + expected + "', got '" + actual + "'");
        }
    }

    private static void assertTrue(boolean cond, String label) {
        if (!cond) throw new AssertionError(label + ": expected true");
    }
}
