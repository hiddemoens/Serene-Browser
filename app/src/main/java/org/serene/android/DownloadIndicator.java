package org.serene.android;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;

final class DownloadIndicator extends FrameLayout {
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ImageView icon;
    private final float inset;
    private WebsiteDownloads.Transfer transfer;
    private ValueAnimator progress;
    private float fraction;
    private int accent;

    DownloadIndicator(Context context, SereneChrome ui, Runnable openDownloads) {
        super(context);
        inset = ui.dp(3);
        ring.setStrokeWidth(ui.dp(2));
        ring.setStrokeCap(Paint.Cap.ROUND);
        ring.setStyle(Paint.Style.STROKE);
        icon = ui.icon(R.drawable.ic_downloads, SereneChrome.TEXT, null, null);
        addView(icon, new LayoutParams(ui.dp(24), ui.dp(24), Gravity.CENTER));
        ui.action(this, Color.TRANSPARENT, 24, openDownloads);
    }

    void theme(int color) {
        accent = color;
        icon.setColorFilter(color);
        invalidate();
    }

    void showTransfer(WebsiteDownloads.Transfer next) {
        boolean sameFile = transfer != null && transfer.id().equals(next.id());
        transfer = next;
        if (progress != null) progress.cancel();
        float target = next.fraction();
        if (sameFile && fraction >= 0 && target > fraction && ValueAnimator.areAnimatorsEnabled()) {
            progress = ValueAnimator.ofFloat(fraction, target);
            progress.setDuration(220);
            progress.addUpdateListener(animation -> {
                fraction = (float) animation.getAnimatedValue();
                invalidate();
            });
            progress.start();
        } else {
            fraction = target;
        }
        icon.setImageResource(switch (next.state()) {
            case ACTIVE -> R.drawable.ic_downloads;
            case SAVED -> R.drawable.ic_check;
            case FAILED -> R.drawable.ic_close;
        });
        setContentDescription(switch (next.state()) {
            case ACTIVE -> target < 0 ? "Downloading. Open Downloads"
                    : "Downloading, " + Math.round(100 * target) + " percent. Open Downloads";
            case SAVED -> "Download saved. Open Downloads";
            case FAILED -> "Download failed. Open Downloads";
        });
        invalidate();
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (transfer == null) return;
        int color = transfer.state() == WebsiteDownloads.TransferState.FAILED ? 0xffe06c75 : accent;
        ring.setColor(color);
        ring.setAlpha(42);
        canvas.drawOval(inset, inset, getWidth() - inset, getHeight() - inset, ring);
        ring.setColor(color);
        float start = -90f;
        float length = transfer.state() == WebsiteDownloads.TransferState.FAILED
                ? 360f : Math.max(4f, fraction * 360f);
        if (fraction < 0 && transfer.state() == WebsiteDownloads.TransferState.ACTIVE) {
            boolean animate = ValueAnimator.areAnimatorsEnabled() && isShown()
                    && getWindowVisibility() == VISIBLE;
            if (animate) {
                start += (SystemClock.uptimeMillis() % 1200) * .3f;
                postInvalidateOnAnimation();
            }
            length = 100f;
        }
        canvas.drawArc(inset, inset, getWidth() - inset, getHeight() - inset, start, length, false, ring);
    }
}
