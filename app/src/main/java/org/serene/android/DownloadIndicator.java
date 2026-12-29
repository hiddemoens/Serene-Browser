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

import java.util.Objects;

final class DownloadIndicator extends FrameLayout {
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ImageView icon;
    private float ringOpacity = 1f;
    private final float inset;
    private final float maximumRadius;
    private final float transferIconScale;
    private WebsiteDownloads.Transfer transfer;
    private ValueAnimator progress;
    private float fraction;
    private int accent;

    DownloadIndicator(Context context, SereneChrome ui, boolean inSidebar, Runnable openDownloads) {
        super(context);
        inset = ui.dp(3);
        ring.setStrokeWidth(ui.dp(inSidebar ? 1.5f : 2f));
        maximumRadius = inSidebar ? (ui.dp(21) - ring.getStrokeWidth()) / 2f : Float.MAX_VALUE;
        transferIconScale = inSidebar ? .7f : 1f;
        ring.setStrokeCap(Paint.Cap.ROUND);
        ring.setStyle(Paint.Style.STROKE);
        icon = ui.icon(R.drawable.ic_downloads, SereneChrome.TEXT, null, null);
        addView(icon, new LayoutParams(ui.dp(24), ui.dp(24), Gravity.CENTER));
        setContentDescription("Downloads");
        ui.action(this, Color.TRANSPARENT, 24, openDownloads);
    }

    void theme(int color) {
        accent = color;
        icon.setColorFilter(color);
        invalidate();
    }

    void showTransfer(WebsiteDownloads.Transfer next) {
        if (Objects.equals(transfer, next)) return;
        if (progress != null) progress.cancel();
        boolean sameFile = next != null && transfer != null && transfer.id().equals(next.id());
        transfer = next;
        float iconScale = next == null ? 1f : transferIconScale;
        icon.setScaleX(iconScale);
        icon.setScaleY(iconScale);
        if (next == null) {
            icon.setImageResource(R.drawable.ic_downloads);
            setContentDescription("Downloads");
            invalidate();
            return;
        }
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

    void setDockProgress(float progress) {
        ringOpacity = Math.max(0f, Math.min(1f, (progress - .78f) / .18f));
        icon.setAlpha(Math.max(0f, Math.min(1f, (progress - .42f) / .38f)));
        invalidate();
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (transfer == null) return;
        int color = transfer.state() == WebsiteDownloads.TransferState.FAILED ? 0xffe06c75 : accent;
        ring.setColor(color);
        float x = getWidth() / 2f;
        float y = getHeight() / 2f;
        float radius = Math.min(maximumRadius, Math.min(x, y) - inset);
        if (radius <= 0f) return;
        ring.setAlpha(Math.round(42 * ringOpacity));
        canvas.drawCircle(x, y, radius, ring);
        ring.setColor(color);
        ring.setAlpha(Math.round(Color.alpha(color) * ringOpacity));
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
        canvas.drawArc(x - radius, y - radius, x + radius, y + radius, start, length, false, ring);
    }
}
