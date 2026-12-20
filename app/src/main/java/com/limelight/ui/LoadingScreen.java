package com.limelight.ui;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.SweepGradient;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.limelight.R;

/**
 * Full-screen black loading screen with just a spinner. The status message only fades in if
 * loading is taking unusually long.
 */
public class LoadingScreen extends Dialog {
    private static final int MESSAGE_DELAY_MS = 5000;
    private static final int MESSAGE_FADE_MS = 300;
    private static final int SPINNER_SIZE_DP = 48;
    private static final int MESSAGE_OFFSET_DP = 60;

    private final TextView messageView;

    public LoadingScreen(Context context, CharSequence message) {
        super(context, R.style.LoadingScreenTheme);

        messageView = new TextView(getContext());
        messageView.setText(message);
        messageView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        messageView.setTextColor(0xB3FFFFFF);
        messageView.setGravity(Gravity.CENTER);
        messageView.setAlpha(0);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.getAttributes().layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        window.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN |
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_FULLSCREEN |
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);

        // The spinner is centered by itself, so it doesn't depend on the message's size
        FrameLayout root = new FrameLayout(getContext());
        root.addView(new Spinner(getContext()),
                new FrameLayout.LayoutParams(dp(SPINNER_SIZE_DP), dp(SPINNER_SIZE_DP), Gravity.CENTER));
        messageView.setTranslationY(dp(MESSAGE_OFFSET_DP));
        root.addView(messageView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        setContentView(root);

        messageView.animate().alpha(1).setStartDelay(MESSAGE_DELAY_MS).setDuration(MESSAGE_FADE_MS);
    }

    public void setMessage(CharSequence message) {
        messageView.setText(message);
    }

    private int dp(int value) {
        return Math.round(value * getContext().getResources().getDisplayMetrics().density);
    }

    /** A white arc with a tail that fades into the background */
    private static class Spinner extends View {
        private static final int ROTATION_MS = 900;
        private static final float STROKE_FRACTION = 0.075f;

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Spinner(Context context) {
            super(context);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            paint.setStrokeWidth(w * STROKE_FRACTION);

            // The gap after the head leaves room for its round cap
            int clear = 0x00FFFFFF;
            paint.setShader(new SweepGradient(w / 2f, h / 2f,
                    new int[] { clear, Color.WHITE, Color.WHITE, clear, clear },
                    new float[] { 0, 0.8f, 0.9f, 0.9f, 1 }));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            // Using the system clock keeps the rotation continuous from one loading screen to the
            // next, and works even if animations are disabled on the device
            float angle = (SystemClock.uptimeMillis() % ROTATION_MS) * 360f / ROTATION_MS;
            float inset = paint.getStrokeWidth() / 2;

            canvas.rotate(angle, getWidth() / 2f, getHeight() / 2f);
            canvas.drawArc(inset, inset, getWidth() - inset, getHeight() - inset, 0, 300, false, paint);
            postInvalidateOnAnimation();
        }
    }
}
