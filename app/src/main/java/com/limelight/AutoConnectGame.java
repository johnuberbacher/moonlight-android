package com.limelight;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

/**
 * The stream, as started by {@link AutoConnect}. Holding Back ends it to reveal
 * {@link AutoConnectSettings}. A short press acts as Back on the PC by sending Escape.
 */
public class AutoConnectGame extends Game {
    private static final int HOLD_MS = 600;
    private static final int ESCAPE_PRESS_MS = 50;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable openSettings = () -> {
        backDown = false;
        finish();
    };
    private boolean backDown;

    @Override
    public boolean handleKeyDown(KeyEvent event) {
        if (!isNavigationBack(event)) {
            return super.handleKeyDown(event);
        }

        if (event.getRepeatCount() == 0) {
            backDown = true;
            handler.removeCallbacks(openSettings);
            handler.postDelayed(openSettings, HOLD_MS);
        }
        else if (event.isLongPress() && backDown) {
            handler.removeCallbacks(openSettings);
            openSettings.run();
        }
        return true;
    }

    @Override
    public boolean handleKeyUp(KeyEvent event) {
        if (!isNavigationBack(event)) {
            return super.handleKeyUp(event);
        }

        handler.removeCallbacks(openSettings);
        if (backDown && !event.isCanceled()) {
            super.handleKeyDown(escapeEvent(KeyEvent.ACTION_DOWN));
            handler.postDelayed(() -> super.handleKeyUp(escapeEvent(KeyEvent.ACTION_UP)), ESCAPE_PRESS_MS);
        }
        backDown = false;
        return true;
    }

    @Override
    protected void onStop() {
        handler.removeCallbacks(openSettings);
        super.onStop();
    }

    // Leaves alone the Back events that Game treats as mouse or gamepad buttons
    private static boolean isNavigationBack(KeyEvent event) {
        if (event.getKeyCode() != KeyEvent.KEYCODE_BACK || !event.hasNoModifiers() ||
                event.getSource() == InputDevice.SOURCE_MOUSE ||
                event.getSource() == InputDevice.SOURCE_MOUSE_RELATIVE) {
            return false;
        }

        // Some gamepads report their Select button as Back. If there's a separate Select button,
        // like on Retroid handhelds, then Back really is Back.
        InputDevice device = event.getDevice();
        return device == null || device.isVirtual() ||
                !device.hasKeys(KeyEvent.KEYCODE_BUTTON_A)[0] ||
                device.hasKeys(KeyEvent.KEYCODE_BUTTON_SELECT)[0];
    }

    private static KeyEvent escapeEvent(int action) {
        long now = SystemClock.uptimeMillis();
        return new KeyEvent(now, now, action, KeyEvent.KEYCODE_ESCAPE, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD);
    }
}
