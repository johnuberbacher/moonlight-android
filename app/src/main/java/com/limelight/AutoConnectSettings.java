package com.limelight;

import android.view.KeyEvent;

import com.limelight.preferences.StreamSettings;

/**
 * Settings opened from a stream started by {@link AutoConnect}. Back returns to the stream.
 */
public class AutoConnectSettings extends StreamSettings {
    private boolean freshBackPress;

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // Back is usually still held when we open, so ignore it until it's pressed again
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                freshBackPress = true;
            }
            if (!freshBackPress) {
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    // Called on all Android versions because the manifest disables OnBackInvokedCallback for us
    @Override
    public void onBackPressed() {
        // AutoConnect is underneath and reconnects when revealed, which applies any changed settings
        finish();
        overridePendingTransition(0, 0);
    }
}
