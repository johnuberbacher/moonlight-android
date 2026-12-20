package com.limelight;

import android.app.Activity;
import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;

import com.limelight.binding.PlatformBinding;
import com.limelight.computers.ComputerDatabaseManager;
import com.limelight.computers.ComputerManagerService;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;
import com.limelight.nvstream.wol.WakeOnLanSender;
import com.limelight.preferences.StreamSettings;
import com.limelight.ui.LoadingScreen;
import com.limelight.utils.Dialog;
import com.limelight.utils.ServerHelper;

import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * Launcher entry point for this fork. If exactly one PC is paired, goes straight to streaming it:
 * resumes whatever is running, or starts Steam Big Picture. Settings sits behind the stream, so
 * that's where holding Back leads. The PC list only opens if there's no PC to use or it can't be reached.
 *
 * This stays at the bottom of the task, underneath Settings and the stream, and connects each time
 * it becomes visible. Sharing one task avoids an app switch animation when the stream opens.
 *
 * This is deliberately self-contained to keep merges from upstream simple.
 */
public class AutoConnect extends Activity {
    private static final int MAX_WAKE_TRIES = 10;

    private String uuid;
    private int wakeTriesLeft;
    private LoadingScreen spinner;
    private boolean bound;

    // Set once we've stopped waiting for the PC. Only used on the main thread.
    private boolean doneWaiting;

    // Changes whenever we start or stop connecting, so that callbacks from an earlier attempt can
    // be ignored. Only used on the main thread.
    private int currentAttempt;

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            ComputerManagerService.ComputerManagerBinder binder =
                    (ComputerManagerService.ComputerManagerBinder) service;
            int attempt = currentAttempt;
            new Thread(() -> {
                binder.waitForReady();
                AutoConnectGame.waitForQuit();
                // Don't trust a cached state. This can wait for the network, so keep it off the main thread.
                binder.invalidateStateForComputer(uuid);
                runOnUiThread(() -> startPolling(binder, attempt));
            }).start();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {}
    };

    @Override
    protected void onStart() {
        super.onStart();

        // We're about to reconnect anyway
        AutoConnectGame.takeInterrupted();

        currentAttempt++;
        doneWaiting = false;
        wakeTriesLeft = MAX_WAKE_TRIES;

        uuid = findOnlyPairedComputer();
        if (uuid == null) {
            openScreen(PcView.class);
            return;
        }

        spinner = new LoadingScreen(this, getString(R.string.applist_connect_msg));
        spinner.setCanceledOnTouchOutside(false);
        spinner.setOnCancelListener(dialog -> openScreen(StreamSettings.class));
        spinner.show();

        bound = bindService(new Intent(this, ComputerManagerService.class), serviceConnection,
                Service.BIND_AUTO_CREATE);
    }

    @Override
    protected void onStop() {
        super.onStop();

        currentAttempt++;
        Dialog.closeDialogs();
        dismissSpinner();
        unbind();
    }

    private void unbind() {
        // Polling stops when the service is unbound
        if (bound) {
            unbindService(serviceConnection);
            bound = false;
        }
    }

    private void dismissSpinner() {
        if (spinner != null) {
            spinner.dismiss();
            spinner = null;
        }
    }

    // Replaces any leftover Moonlight screens with this one
    private void openScreen(Class<? extends Activity> screen) {
        startActivity(newRootIntent(screen));
        finish();
    }

    private Intent newRootIntent(Class<? extends Activity> screen) {
        return new Intent(this, screen)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
    }

    private void showError(int messageId) {
        dismissSpinner();
        Dialog.displayDialog(this, getString(R.string.conn_error_title), getString(messageId),
                () -> openScreen(PcView.class));
    }

    private String findOnlyPairedComputer() {
        String found = null;
        ComputerDatabaseManager dbManager = new ComputerDatabaseManager(this);
        try {
            for (ComputerDetails computer : dbManager.getAllComputers()) {
                // Discovered PCs are saved too, but only paired ones have a pinned certificate
                if (computer.serverCert != null) {
                    if (found != null) {
                        return null;
                    }
                    found = computer.uuid;
                }
            }
        } finally {
            dbManager.close();
        }
        return found;
    }

    private void startPolling(ComputerManagerService.ComputerManagerBinder binder, int attempt) {
        if (attempt != currentAttempt || isFinishing()) {
            return;
        }

        binder.startPolling(details -> {
            if (!uuid.equals(details.uuid) || details.state == ComputerDetails.State.UNKNOWN) {
                return;
            }

            // Polls for a single PC are sequential, so wakeTriesLeft isn't accessed concurrently
            if (details.state == ComputerDetails.State.OFFLINE && details.macAddress != null && --wakeTriesLeft >= 0) {
                try {
                    WakeOnLanSender.sendWolPacket(details);
                    binder.invalidateStateForComputer(uuid);
                    return;
                } catch (IOException e) {
                    // We couldn't send anything, so report it as offline
                    e.printStackTrace();
                }
            }

            runOnUiThread(() -> onComputerResult(details, binder, attempt));
        });
    }

    private void onComputerResult(ComputerDetails details, ComputerManagerService.ComputerManagerBinder binder,
                                  int attempt) {
        if (attempt != currentAttempt || doneWaiting || isFinishing()) {
            return;
        }
        doneWaiting = true;
        unbind();

        if (details.state != ComputerDetails.State.ONLINE) {
            showError(R.string.error_pc_offline);
        }
        else if (details.pairState != PairingManager.PairState.PAIRED) {
            showError(R.string.scut_not_paired);
        }
        else {
            new Thread(() -> startStream(details, binder, attempt)).start();
        }
    }

    private void startStream(ComputerDetails details, ComputerManagerService.ComputerManagerBinder binder, int attempt) {
        NvApp target = null;
        int errorId = R.string.auto_connect_no_steam;
        try {
            NvHTTP http = new NvHTTP(ServerHelper.getCurrentAddressFromComputer(details), details.httpsPort,
                    binder.getUniqueId(), details.serverCert, PlatformBinding.getCryptoProvider(this));
            target = chooseApp(http.getAppList(), details.runningGameId);
        } catch (IOException | XmlPullParserException e) {
            e.printStackTrace();
            errorId = R.string.auto_connect_no_app_list;
        }

        // We can still resume a running app without knowing anything else about it
        if (target == null && details.runningGameId != 0) {
            target = new NvApp("app", details.runningGameId, false);
        }

        final NvApp app = target;
        final int finalErrorId = errorId;
        runOnUiThread(() -> {
            // The user may have left while we were waiting
            if (attempt != currentAttempt || isFinishing()) {
                return;
            }

            if (app == null) {
                showError(finalErrorId);
                return;
            }

            startActivities(new Intent[] {
                    new Intent(this, AutoConnectSettings.class),
                    ServerHelper.createStartIntent(this, app, details, binder)
                            .setClass(this, AutoConnectGame.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            });
            // Both sides show the same loading screen, so switch without a visible transition
            overridePendingTransition(0, 0);
        });
    }

    // Prefers the running app, then Steam Big Picture, then anything else named after Steam
    private static NvApp chooseApp(List<NvApp> apps, int runningAppId) {
        NvApp bigPicture = null;
        NvApp steam = null;
        for (NvApp app : apps) {
            String name = app.getAppName().toLowerCase(Locale.ROOT);
            if (runningAppId != 0) {
                if (app.getAppId() == runningAppId) {
                    return app;
                }
            }
            else if (bigPicture == null && name.contains("big picture")) {
                bigPicture = app;
            }
            else if (steam == null && name.contains("steam")) {
                steam = app;
            }
        }
        return bigPicture != null ? bigPicture : steam;
    }
}
