package org.serene.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;

import android.graphics.SurfaceTexture;
import android.view.TextureView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class GeckoTextureTest {
    @Test public void forwardsLifecycleButNeverRecreatesSurfaceForPresentedFrames() {
        var events = new ArrayList<String>();
        var texture = new SurfaceTexture(0);
        var listener = new GeckoTexture(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                assertSame(texture, surface);
                events.add("available " + width + "x" + height);
            }

            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
                assertSame(texture, surface);
                events.add("resize " + width + "x" + height);
            }

            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                assertSame(texture, surface);
                events.add("destroy");
                return false;
            }

            @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {
                events.add("frame");
            }
        });
        listener.onSurfaceTextureAvailable(texture, 400, 800);
        listener.onSurfaceTextureUpdated(texture);
        listener.onSurfaceTextureSizeChanged(texture, 800, 400);
        listener.onSurfaceTextureUpdated(texture);
        assertFalse(listener.onSurfaceTextureDestroyed(texture));
        texture.release();
        assertEquals(List.of("available 400x800", "resize 800x400", "destroy"), events);
    }
}
