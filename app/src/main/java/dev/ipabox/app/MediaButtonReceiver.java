// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.view.KeyEvent;

/**
 * Receives hardware/Bluetooth media button broadcasts and forwards them to {@link MediaBridge}.
 */
public final class MediaButtonReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())) return;
        KeyEvent ev;
        if (Build.VERSION.SDK_INT >= 33) {
            ev = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent.class);
        } else {
            @SuppressWarnings("deprecation")
            KeyEvent legacy = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
            ev = legacy;
        }
        if (ev == null || ev.getAction() != KeyEvent.ACTION_DOWN) return;
        String action;
        switch (ev.getKeyCode()) {
            case KeyEvent.KEYCODE_MEDIA_PLAY:
                action = "play";
                break;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                action = "pause";
                break;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_HEADSETHOOK:
                action = "play_pause";
                break;
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                action = "next";
                break;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                action = "prev";
                break;
            case KeyEvent.KEYCODE_MEDIA_STOP:
                action = "stop";
                break;
            default:
                return;
        }
        MediaBridge.handleControlAction(context, action);
    }
}
