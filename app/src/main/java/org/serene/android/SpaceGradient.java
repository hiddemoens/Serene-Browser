/* Adapted from Zen Desktop's ZenGradientGenerator, licensed under MPL 2.0. */
package org.serene.android;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;

import org.json.JSONArray;
import org.json.JSONObject;

/** Zen Desktop's gradient on an opaque Android surface. */
final class SpaceGradient {
    private static final int STOP_COUNT = 12;
    private static final int OVERLAY_STRIPS = 64;
    private static final double BASE_END = .75;
    private static final double OVERLAY_ALPHA = .9;

    private final int[] colors;
    private final boolean custom;
    private final int underlay;
    private final double strength;
    private Shader base;
    private Shader[] overlays;
    private int solid;

    SpaceGradient(int[] colors, JSONObject theme, boolean useSavedColors, boolean light) {
        this.colors = colors.clone();
        underlay = light ? 255 : 19;
        double intensity = clamp(((theme == null ? .5 : theme.optDouble("opacity", .5)) - .3) / .5);
        double squared = intensity * intensity;
        strength = (.2 + .68 * squared) * (1 - .18 * squared);

        JSONArray stops = theme == null || !useSavedColors ? null : theme.optJSONArray("gradientColors");
        boolean hasCustom = false;
        boolean[] customStops = new boolean[colors.length];
        int primary = 0;
        if (stops != null && stops.length() == colors.length) {
            for (int i = 0; i < stops.length(); i++) {
                JSONObject stop = stops.optJSONObject(i);
                if (stop == null) continue;
                if (stop.optBoolean("isPrimary")) primary = i;
                customStops[i] = stop.optBoolean("isCustom");
                if (customStops[i]) {
                    hasCustom = true;
                    this.colors[i] = displayColor(colors[i], stop);
                }
            }
        }
        custom = hasCustom;
        if (custom) {
            for (int i = 0; i < colors.length; i++) {
                if (!customStops[i]) this.colors[i] = painted(rgb(colors[i]));
            }
        } else if (primary > 0) {
            int color = this.colors[primary];
            System.arraycopy(this.colors, 0, this.colors, 1, primary);
            this.colors[0] = color;
        }
        solid = this.colors[0];
    }

    private int displayColor(int color, JSONObject stop) {
        String hex = stop.optString("c");
        int alpha = 255;
        if (hex.matches("#[0-9a-fA-F]{4}")) {
            alpha = Character.digit(hex.charAt(4), 16) * 17;
        } else if (hex.matches("#[0-9a-fA-F]{8}")) {
            alpha = Integer.parseInt(hex.substring(7), 16);
        }
        double opacity = alpha / 255.0;
        return opaque(mix(underlay, Color.red(color), opacity),
                mix(underlay, Color.green(color), opacity), mix(underlay, Color.blue(color), opacity));
    }

    void resize(Rect bounds) {
        float width = bounds.width(), height = bounds.height();
        float centerX = bounds.exactCenterX(), centerY = bounds.exactCenterY();
        if (colors.length == 1) {
            if (!custom) solid = painted(rgb(colors[0]));
            return;
        }
        if (custom) {
            float dx = -.5f, dy = -(float) Math.sqrt(.75);
            float halfSpan = (Math.abs(dx) * width + Math.abs(dy) * height) / 2;
            base = new LinearGradient(centerX - dx * halfSpan, centerY - dy * halfSpan,
                    centerX + dx * halfSpan, centerY + dy * halfSpan, colors, null, Shader.TileMode.CLAMP);
            return;
        }

        float aspect = height / width;
        float dx = Math.min(width, width / aspect);
        float dy = Math.min(height, height * aspect);
        double[] first = toOklab(colors[0]);
        double[] second = toOklab(colors[1]);
        int[] samples = new int[STOP_COUNT];
        for (int i = 0; i < samples.length; i++) {
            samples[i] = painted(baseAt(first, second, i / (double) (samples.length - 1)));
        }
        base = new LinearGradient(centerX - dx / 2, centerY - dy / 2,
                centerX + dx / 2, centerY + dy / 2, samples, null, Shader.TileMode.CLAMP);
        if (colors.length > 2) {
            overlays = new Shader[OVERLAY_STRIPS];
            double[] accent = rgb(colors[2]);
            for (int strip = 0; strip < overlays.length; strip++) {
                double x = (strip + .5) / overlays.length;
                int[] stops = new int[STOP_COUNT];
                for (int i = 1; i < stops.length; i++) {
                    double y = i / (double) (stops.length - 1);
                    stops[i] = overlayStop(baseAt(first, second, referencePosition(x, y)), accent,
                            y * OVERLAY_ALPHA);
                }
                stops[0] = stops[1] & 0x00ffffff;
                overlays[strip] = new LinearGradient(0, bounds.top, 0, bounds.bottom,
                        stops, null, Shader.TileMode.CLAMP);
            }
        }
    }

    void draw(Canvas canvas, Rect bounds, Paint paint) {
        paint.setColor(base == null ? solid : Color.WHITE);
        paint.setShader(base);
        canvas.drawRect(bounds, paint);
        if (overlays == null) return;
        int stripWidth = (bounds.width() + overlays.length - 1) / overlays.length;
        for (int i = 0; i < overlays.length; i++) {
            int left = bounds.left + i * stripWidth;
            if (left >= bounds.right) break;
            paint.setShader(overlays[i]);
            canvas.drawRect(left, bounds.top, Math.min(left + stripWidth, bounds.right), bounds.bottom, paint);
        }
        paint.setShader(null);
    }

    private static double referencePosition(double x, double y) {
        double dy = 1 / 1.6;
        return clamp((x + (y - (1 - dy) / 2) * dy) / (1 + dy * dy));
    }

    private static double[] baseAt(double[] first, double[] second, double position) {
        double t = clamp(position / BASE_END);
        return fromOklab(mix(first[0], second[0], t), mix(first[1], second[1], t),
                mix(first[2], second[2], t));
    }

    private int overlayStop(double[] base, double[] accent, double amount) {
        double alpha = amount;
        double[] target = new double[3];
        for (int i = 0; i < 3; i++) {
            double channel = fromLinear(mix(toLinear(base[i]), toLinear(accent[i]), amount));
            target[i] = mix(underlay, channel, strength);
            base[i] = mix(underlay, base[i], strength);
            if (target[i] < base[i]) {
                alpha = Math.max(alpha, (base[i] - target[i]) / base[i]);
            } else if (target[i] > base[i]) {
                alpha = Math.max(alpha, (target[i] - base[i]) / (255 - base[i]));
            }
        }
        return Color.argb(channel(alpha * 255),
                channel((target[0] - base[0] * (1 - alpha)) / alpha),
                channel((target[1] - base[1] * (1 - alpha)) / alpha),
                channel((target[2] - base[2] * (1 - alpha)) / alpha));
    }

    private int painted(double[] color) {
        return opaque(mix(underlay, color[0], strength), mix(underlay, color[1], strength),
                mix(underlay, color[2], strength));
    }

    private static double[] rgb(int color) {
        return new double[]{Color.red(color), Color.green(color), Color.blue(color)};
    }

    private static double[] toOklab(int color) {
        double r = toLinear(Color.red(color)), g = toLinear(Color.green(color)), b = toLinear(Color.blue(color));
        double l = Math.cbrt(.4122214708 * r + .5363325363 * g + .0514459929 * b);
        double m = Math.cbrt(.2119034982 * r + .6806995451 * g + .1073969566 * b);
        double s = Math.cbrt(.0883024619 * r + .2817188376 * g + .6299787005 * b);
        return new double[]{
                .2104542553 * l + .793617785 * m - .0040720468 * s,
                1.9779984951 * l - 2.428592205 * m + .4505937099 * s,
                .0259040371 * l + .7827717662 * m - .808675766 * s
        };
    }

    private static double[] fromOklab(double lightness, double a, double b) {
        double l = cube(lightness + .3963377774 * a + .2158037573 * b);
        double m = cube(lightness - .1055613458 * a - .0638541728 * b);
        double s = cube(lightness - .0894841775 * a - 1.291485548 * b);
        return new double[]{
                fromLinear(4.0767416621 * l - 3.3077115913 * m + .2309699292 * s),
                fromLinear(-1.2684380046 * l + 2.6097574011 * m - .3413193965 * s),
                fromLinear(-.0041960863 * l - .7034186147 * m + 1.707614701 * s)
        };
    }

    private static double toLinear(double channel) {
        double value = channel / 255;
        return value <= .04045 ? value / 12.92 : Math.pow((value + .055) / 1.055, 2.4);
    }

    private static double fromLinear(double value) {
        double gamma = value <= .0031308 ? value * 12.92 : 1.055 * Math.pow(value, 1 / 2.4) - .055;
        return 255 * clamp(gamma);
    }

    private static double mix(double first, double second, double t) {
        return first + (second - first) * t;
    }

    private static double clamp(double value) {
        return Math.max(0, Math.min(1, value));
    }

    private static double cube(double value) {
        return value * value * value;
    }

    private static int opaque(double r, double g, double b) {
        return Color.rgb(channel(r), channel(g), channel(b));
    }

    private static int channel(double value) {
        return (int) Math.round(Math.max(0, Math.min(255, value)));
    }
}
