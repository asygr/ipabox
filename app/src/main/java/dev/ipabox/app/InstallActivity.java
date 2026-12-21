// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Locale;

/**
 * Receives shared or opened .ipa files and forwards them to ContainerActivity.
 */
public final class InstallActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            if (Setup.needed(this)) {
                Toast.makeText(this, R.string.ipa_no_ios, Toast.LENGTH_LONG).show();
                return;
            }
            Intent incoming = getIntent();
            if (incoming != null && Intent.ACTION_VIEW.equals(incoming.getAction()) && incoming.getData() != null
                    && "itms-services".equalsIgnoreCase(incoming.getData().getScheme())) {
                Intent ota = new Intent(this, LauncherActivity.class)
                        .setAction(OtaInstaller.ACTION_OTA)
                        .setData(incoming.getData())
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                startActivity(ota);
                return;
            }
            ClipData clip = null;
            for (Uri u : files(incoming)) {
                String name = IpaInstaller.displayName(this, u);
                if (name != null && !name.toLowerCase(Locale.ROOT).endsWith(".ipa")) {
                    Toast.makeText(this, getString(R.string.ipa_not_ipa, name), Toast.LENGTH_LONG).show();
                    continue;
                }
                if (clip == null) clip = ClipData.newRawUri(null, u);
                else clip.addItem(new ClipData.Item(u));
            }
            if (clip == null) return;
            Intent i = new Intent(this, LauncherActivity.class)
                    .setAction(IpaInstaller.ACTION)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.setClipData(clip);
            try {
                startActivity(i);
            } catch (SecurityException e) {
                Toast.makeText(this, getString(R.string.ipa_read_failed, clip.getItemAt(0).getUri()), Toast.LENGTH_LONG).show();
            }
        } finally {
            finish();
        }
    }

    private static ArrayList<Uri> clipFiles(ClipData clip, boolean single) {
        ArrayList<Uri> out = new ArrayList<>();
        if (clip == null) return out;
        for (int i = 0; i < clip.getItemCount(); ++i) {
            Uri uri = clip.getItemAt(i).getUri();
            if (uri == null || !"content".equals(uri.getScheme()) || out.contains(uri)) continue;
            out.add(uri);
            if (single) break;
        }
        return out;
    }

    private static ArrayList<Uri> files(Intent intent) {
        ArrayList<Uri> out = new ArrayList<>();
        String action = intent == null ? null : intent.getAction();
        if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null) {
            out.add(intent.getData());
        } else if (Intent.ACTION_SEND.equals(action) || Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            boolean single = Intent.ACTION_SEND.equals(action);
            if (!intent.hasExtra(Intent.EXTRA_STREAM)) return clipFiles(intent.getClipData(), single);
            if (single) {
                Object stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                if (stream instanceof Uri) out.add((Uri) stream);
            } else {
                ArrayList<?> streams = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                // As with ClipData, each URI should create one job in first-seen order.
                LinkedHashSet<Uri> unique = new LinkedHashSet<>();
                if (streams != null) for (Object stream : streams)
                    if (stream instanceof Uri) unique.add((Uri) stream);
                out.addAll(unique);
            }
        }
        return out;
    }
}
