package org.serene.android;

import android.graphics.SurfaceTexture;
import android.view.TextureView;

import org.mozilla.geckoview.GeckoView;

/** Keep Gecko's surface alive between frames while retaining TextureView capture and clipping. */
final class GeckoTexture implements TextureView.SurfaceTextureListener {
    private final TextureView.SurfaceTextureListener delegate;

    static void configure(GeckoView page) {
        page.setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW);
        // Recheck SurfaceViewWrapper.ListenerWrapper when updating GeckoView. Other builds
        // may do more than recreate the Surface in onSurfaceTextureUpdated.
        if (!"20261218144139".equals(org.mozilla.geckoview.BuildConfig.MOZ_APP_BUILDID)) return;
        for (int i = 0; i < page.getChildCount(); i++) {
            if (!(page.getChildAt(i) instanceof TextureView texture)) continue;
            var listener = texture.getSurfaceTextureListener();
            if (listener != null && listener.getClass().getName().equals("org.mozilla.gecko.SurfaceViewWrapper$ListenerWrapper")) {
                texture.setSurfaceTextureListener(new GeckoTexture(listener));
            }
        }
    }

    GeckoTexture(TextureView.SurfaceTextureListener delegate) {
        this.delegate = delegate;
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
        delegate.onSurfaceTextureAvailable(surface, width, height);
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
        delegate.onSurfaceTextureSizeChanged(surface, width, height);
    }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
        return delegate.onSurfaceTextureDestroyed(surface);
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {
        // TextureView already displayed the frame. Reporting a surface change requests another.
    }
}
