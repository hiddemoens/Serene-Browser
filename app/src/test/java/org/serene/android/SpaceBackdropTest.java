package org.serene.android;

import static org.junit.Assert.assertEquals;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class SpaceBackdropTest {
    @Test public void morphBlendsColorsAndRestoresSourceOnReversal() {
        var source = new SpaceBackdrop(0, new int[]{Color.RED}, false, null);
        var destination = new SpaceBackdrop(0, new int[]{Color.BLUE}, false, null);
        var morph = new SpaceBackdrop.Morph(source, destination);
        morph.setBounds(0, 0, 8, 8);
        var frame = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        var canvas = new Canvas(frame);

        morph.draw(canvas);
        int start = frame.getPixel(4, 4);
        morph.setProgress(1f);
        morph.draw(canvas);
        int end = frame.getPixel(4, 4);

        morph.setProgress(.5f);
        morph.draw(canvas);
        int middle = frame.getPixel(4, 4);
        assertEquals(255, Color.alpha(middle));
        assertEquals((Color.red(start) + Color.red(end)) / 2f, Color.red(middle), 1f);
        assertEquals((Color.blue(start) + Color.blue(end)) / 2f, Color.blue(middle), 1f);

        morph.setProgress(0f);
        morph.draw(canvas);
        assertEquals(start, frame.getPixel(4, 4));
    }
}
