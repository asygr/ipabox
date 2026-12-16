// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/**
 * Translucent shortcut trampoline that dispatches pinned/dynamic Home Screen iOS app shortcuts
 * straight into their dedicated singleTask ContainerActivity slot without surfacing LauncherActivity.
 */
public final class ShortcutLaunchActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent incoming = getIntent();
        String bundleId = incoming != null ? incoming.getStringExtra(ContainerActivity.EXTRA_BUNDLE_ID) : null;
        String appName = incoming != null ? incoming.getStringExtra(ContainerActivity.EXTRA_APP_NAME) : null;

        if (Setup.needed(this)) {
            startActivity(new Intent(this, SetupActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
            return;
        }

        if (bundleId != null && !bundleId.isEmpty()) {
            if (!AppRegistry.isInstalled(this, bundleId)) {
                HomeShortcuts.removeForApp(this, bundleId);
                Toast.makeText(this, R.string.shortcut_app_uninstalled, Toast.LENGTH_LONG).show();
                finish();
                return;
            }
            String label = (appName != null && !appName.isEmpty()) ? appName : bundleId;
            startActivity(ContainerActivity.launchIntent(this, bundleId, label));
            finish();
            return;
        }

        startActivity(new Intent(this, LauncherActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }
}
