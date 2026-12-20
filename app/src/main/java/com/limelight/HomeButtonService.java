package com.limelight;

import android.accessibilityservice.AccessibilityService;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Lets {@link AutoConnectGame} use the Home button while streaming. Android never sends Home to
 * ordinary apps. This sees no screen content, and passes every other key straight through.
 */
public class HomeButtonService extends AccessibilityService {
    private boolean consumingPress;

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (!isHomeButton(event)) {
            return false;
        }

        // Handle the whole press the same way, even if the stream starts or ends in the middle of it
        AutoConnectGame game = AutoConnectGame.getActiveStream();
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            consumingPress = game != null;
        }
        if (consumingPress && game != null) {
            game.onHomeKey(event, () -> performGlobalAction(GLOBAL_ACTION_HOME));
        }
        return consumingPress;
    }

    private static boolean isHomeButton(KeyEvent event) {
        // Retroid handhelds report their Home button as the keyboard's Home key, but on the gamepad
        return event.getKeyCode() == KeyEvent.KEYCODE_HOME ||
                (event.getKeyCode() == KeyEvent.KEYCODE_MOVE_HOME && event.getDevice() != null &&
                        event.getDevice().supportsSource(InputDevice.SOURCE_GAMEPAD));
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {}

    @Override
    public void onInterrupt() {}
}
