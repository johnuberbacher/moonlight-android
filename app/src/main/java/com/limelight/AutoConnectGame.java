package com.limelight;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.widget.Toast;

import com.limelight.binding.PlatformBinding;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.preferences.PreferenceConfiguration;

import org.xmlpull.v1.XmlPullParserException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;

/**
 * The stream, as started by {@link AutoConnect}. Holding Back ends it to reveal
 * {@link AutoConnectSettings}. A short press acts as Back on the PC by sending B, or
 * Escape if there's no controller.
 *
 * If {@link HomeButtonService} is enabled, Home opens the Steam menu, pressing it twice ends the
 * session on the PC and goes home, and holding it goes home but leaves the session running.
 */
public class AutoConnectGame extends Game {
    private static final int HOLD_MS = 600;
    private static final int KEY_PRESS_MS = 50;
    private static final int GAMEPAD_PRESS_MS = 100;
    private static final int DOUBLE_PRESS_MS = 300;
    private static final int QUIT_TIMEOUT_MS = 15000;
    private static final int QUIT_RETRY_MS = 500;
    private static final int MAX_QUIT_WAIT_MS = 20000;

    // The stream that's connected and on screen, if any. Only used on the main thread.
    private static AutoConnectGame activeStream;
    private static volatile Thread quitThread;

    // Set if the system stopped the last stream, such as by turning the screen off, rather than the
    // user leaving it. Only used on the main thread.
    private static boolean interrupted;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable openSettings = () -> {
        backDown = false;
        finish();
    };
    private boolean steamMenuPending;
    private final Runnable openSteamMenu = () -> {
        steamMenuPending = false;
        openSteamMenu();
    };
    private boolean backDown;
    private Runnable pendingHomeHold;
    private boolean streamConnected;
    private boolean resumed;

    static AutoConnectGame getActiveStream() {
        return activeStream;
    }

    /** Returns whether the last stream was interrupted, and forgets about it */
    static boolean takeInterrupted() {
        boolean wasInterrupted = interrupted;
        interrupted = false;
        return wasInterrupted;
    }

    /** Waits for the PC to finish ending the last session, so that we don't resume it */
    static void waitForQuit() {
        Thread thread = quitThread;
        if (thread != null) {
            try {
                // The PC could hang while closing a game, so don't wait forever
                thread.join(MAX_QUIT_WAIT_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public void connectionStarted() {
        super.connectionStarted();
        runOnUiThread(() -> {
            streamConnected = true;
            updateActiveStream();
        });
    }

    @Override
    public void connectionTerminated(int errorCode) {
        // Give Home back to the system while the error is showing
        runOnUiThread(() -> {
            streamConnected = false;
            updateActiveStream();
        });
        super.connectionTerminated(errorCode);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        updateActiveStream();
    }

    @Override
    protected void onPause() {
        resumed = false;
        updateActiveStream();
        super.onPause();
    }

    private void updateActiveStream() {
        if (streamConnected && resumed && !isFinishing()) {
            activeStream = this;
        }
        else if (activeStream == this) {
            activeStream = null;
        }
    }

    void onHomeKey(KeyEvent event, Runnable goHome) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() > 0) {
                return;
            }

            LimeLog.info("Home pressed" + (steamMenuPending ? " twice" : ""));
            if (steamMenuPending) {
                handler.removeCallbacks(openSteamMenu);
                steamMenuPending = false;
                endSessionOnPc();
                goHome.run();
                // In case the home screen doesn't cover us
                finish();
                return;
            }

            pendingHomeHold = () -> {
                pendingHomeHold = null;
                goHome.run();
            };
            handler.postDelayed(pendingHomeHold, HOLD_MS);
        }
        else if (pendingHomeHold != null) {
            handler.removeCallbacks(pendingHomeHold);
            pendingHomeHold = null;
            if (!event.isCanceled()) {
                steamMenuPending = true;
                handler.postDelayed(openSteamMenu, DOUBLE_PRESS_MS);
            }
        }
    }

    private void endSessionOnPc() {
        Context context = getApplicationContext();
        Intent intent = getIntent();
        Thread thread = new Thread(() -> {
            long deadline = SystemClock.elapsedRealtime() + QUIT_TIMEOUT_MS;
            while (true) {
                try {
                    X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                            .generateCertificate(new ByteArrayInputStream(intent.getByteArrayExtra(EXTRA_SERVER_CERT)));
                    NvHTTP http = new NvHTTP(
                            new ComputerDetails.AddressTuple(intent.getStringExtra(EXTRA_HOST),
                                    intent.getIntExtra(EXTRA_PORT, NvHTTP.DEFAULT_HTTP_PORT)),
                            intent.getIntExtra(EXTRA_HTTPS_PORT, 0), intent.getStringExtra(EXTRA_UNIQUEID),
                            cert, PlatformBinding.getCryptoProvider(context));
                    if (http.quitApp()) {
                        LimeLog.info("Ended the session on the PC");
                        return;
                    }
                } catch (IOException | XmlPullParserException | CertificateException e) {
                    // Sunshine can refuse until it notices that we've disconnected
                    LimeLog.warning("Couldn't end the session yet: " + e);
                }

                if (SystemClock.elapsedRealtime() >= deadline) {
                    handler.post(() -> Toast.makeText(context, R.string.quit_failed, Toast.LENGTH_LONG).show());
                    return;
                }
                SystemClock.sleep(QUIT_RETRY_MS);
            }
        }, "End session on PC");
        quitThread = thread;
        thread.start();
    }

    private void openSteamMenu() {
        // The Guide button also works inside games, but it needs a controller to come from
        InputDevice gamepad = findGamepad();
        if (gamepad == null) {
            LimeLog.info("Opening the Steam menu with Ctrl+1");
            pressOnPc(KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON,
                    KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_1);
            return;
        }

        LimeLog.info("Opening the Steam menu with Guide on " + gamepad.getName());
        pressOnGamepad(gamepad, KeyEvent.KEYCODE_BUTTON_MODE);
    }

    private void goBackOnPc() {
        // Keyboard input makes Steam and many games switch to keyboard prompts, so avoid it if we can
        InputDevice gamepad = findGamepad();
        if (gamepad == null) {
            pressOnPc(0, KeyEvent.KEYCODE_ESCAPE);
            return;
        }

        // ControllerHandler swaps A and B if that's enabled, so ask for the one that ends up as B
        boolean flipped = PreferenceConfiguration.readPreferences(this).flipFaceButtons;
        pressOnGamepad(gamepad, flipped ? KeyEvent.KEYCODE_BUTTON_A : KeyEvent.KEYCODE_BUTTON_B);
    }

    private void pressOnGamepad(InputDevice gamepad, int keyCode) {
        super.handleKeyDown(gamepadEvent(KeyEvent.ACTION_DOWN, gamepad, keyCode));
        handler.postDelayed(() -> {
            if (!isDestroyed()) {
                super.handleKeyUp(gamepadEvent(KeyEvent.ACTION_UP, gamepad, keyCode));
            }
        }, GAMEPAD_PRESS_MS);
    }

    private static InputDevice findGamepad() {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice device = InputDevice.getDevice(id);
            if (device != null && !device.isVirtual() &&
                    device.supportsSource(InputDevice.SOURCE_GAMEPAD) &&
                    device.supportsSource(InputDevice.SOURCE_JOYSTICK)) {
                return device;
            }
        }
        return null;
    }

    private static KeyEvent gamepadEvent(int action, InputDevice gamepad, int keyCode) {
        long now = SystemClock.uptimeMillis();
        return new KeyEvent(now, now, action, keyCode, 0, 0,
                gamepad.getId(), 0, 0, InputDevice.SOURCE_GAMEPAD);
    }

    /** Presses the keys in order, then releases them in reverse */
    private void pressOnPc(int metaState, int... keyCodes) {
        for (int keyCode : keyCodes) {
            super.handleKeyDown(keyEvent(KeyEvent.ACTION_DOWN, keyCode, metaState));
        }
        handler.postDelayed(() -> {
            for (int i = keyCodes.length - 1; i >= 0; i--) {
                super.handleKeyUp(keyEvent(KeyEvent.ACTION_UP, keyCodes[i], i > 0 ? metaState : 0));
            }
        }, KEY_PRESS_MS);
    }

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
            goBackOnPc();
        }
        backDown = false;
        return true;
    }

    @Override
    protected void onStop() {
        // Game always finishes itself when stopped, so check this first
        interrupted = !isFinishing();

        handler.removeCallbacks(openSettings);
        handler.removeCallbacks(openSteamMenu);
        if (pendingHomeHold != null) {
            handler.removeCallbacks(pendingHomeHold);
            pendingHomeHold = null;
        }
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

    private static KeyEvent keyEvent(int action, int keyCode, int metaState) {
        long now = SystemClock.uptimeMillis();
        return new KeyEvent(now, now, action, keyCode, 0, metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD);
    }
}
