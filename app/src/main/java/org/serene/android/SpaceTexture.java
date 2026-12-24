package org.serene.android;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;

import org.json.JSONObject;

/** Zen's textureType selects the tile. The numeric texture value controls its strength. */
record SpaceTexture(String type, float strength) {
    static final SpaceTexture NONE = new SpaceTexture("none", 0);

    static SpaceTexture read(JSONObject theme) {
        if (theme == null) return NONE;
        float amount = (float) theme.optDouble("texture", 0);
        if (!Float.isFinite(amount)) return NONE;
        amount = Math.max(0, Math.min(1, amount));
        String name = theme.optString("textureType", amount > 0 ? "grain" : "none");
        return switch (name) {
            case "none" -> NONE;
            case "grain", "denim", "tweed", "sand" -> new SpaceTexture(name, amount);
            default -> amount > 0 ? new SpaceTexture("grain", amount) : NONE;
        };
    }

    Paint paint(Resources resources) {
        int asset = switch (type) {
            case "grain" -> R.drawable.zen_grain;
            case "sand" -> R.drawable.zen_sand;
            case "denim" -> R.drawable.zen_denim;
            case "tweed" -> R.drawable.zen_tweed;
            default -> 0;
        };
        if (asset == 0 || strength <= 0) return null;
        Bitmap tile = ((BitmapDrawable) resources.getDrawable(asset, null)).getBitmap();
        BitmapShader shader = new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        float size = (type.equals("grain") ? 155 : 100) * resources.getDisplayMetrics().density;
        Matrix matrix = new Matrix();
        matrix.setScale(size / tile.getWidth(), size / tile.getHeight());
        shader.setLocalMatrix(matrix);
        Paint paint = new Paint();
        paint.setShader(shader);
        paint.setFilterBitmap(type.equals("denim") || type.equals("tweed"));
        float alpha = switch (type) {
            case "sand" -> .3f;
            case "grain" -> .7f;
            default -> .85f;
        };
        paint.setAlpha(Math.round(255 * strength * alpha));
        return paint;
    }
}
