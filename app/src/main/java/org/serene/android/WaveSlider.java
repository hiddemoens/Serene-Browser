package org.serene.android;

import static org.serene.android.SereneChrome.LINE;
import static org.serene.android.SereneChrome.TEXT;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.widget.SeekBar;

final class WaveSlider extends SeekBar {
    private final WaveTrack track;

    WaveSlider(Context context, SereneChrome ui, int color) {
        super(context);
        int thumbOffset = ui.dp(2.5f);
        GradientDrawable thumb = new GradientDrawable();
        thumb.setColor(ui.resolve(TEXT));
        thumb.setSize(thumbOffset * 2, ui.dp(22));
        thumb.setCornerRadius(thumbOffset);
        setThumb(thumb);
        setThumbOffset(thumbOffset);
        setThumbTintList(null);
        track = new WaveTrack(ui, color);
        setProgressDrawable(track);
    }

    void setWaveColor(int color) {
        track.color = color;
        track.invalidateSelf();
    }

    private final class WaveTrack extends Drawable {
        private final SereneChrome ui;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private int color;

        WaveTrack(SereneChrome ui, int color) {
            this.ui = ui;
            this.color = color;
        }

        @Override public void draw(Canvas canvas) {
            var bounds = getBounds();
            float w = bounds.width();
            float y = bounds.exactCenterY();
            float fraction = getProgress() / (float) Math.max(1, getMax());
            path.rewind();
            path.moveTo(bounds.left, y);
            for (int i = 1; i <= 96; i++) {
                float x = i / 96f;
                path.lineTo(bounds.left + w * x, y + ui.dp(4) * (float) Math.sin(x * Math.PI * 8));
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(ui.dp(3));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(ui.resolve(LINE));
            canvas.drawPath(path, paint);
            canvas.save();
            canvas.clipRect(bounds.left, y - ui.dp(7), bounds.left + w * fraction, y + ui.dp(7));
            paint.setColor(color);
            canvas.drawPath(path, paint);
            canvas.restore();
        }

        @Override protected boolean onLevelChange(int level) {
            invalidateSelf();
            return true;
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter filter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
