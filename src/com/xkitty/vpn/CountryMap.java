package com.xkitty.vpn;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.view.animation.PathInterpolator;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Offline dotted map. The marker identifies the country associated with the profile. */
final class CountryMap extends View {
    private static final PathInterpolator FLIGHT = new PathInterpolator(.77f, 0f, .175f, 1f);
    private static Geography geography;

    private static final class Land {
        final Path path = new Path();
        final float markerX, markerY, centerX, centerY, width, height;

        Land(DataInputStream data) throws IOException {
            markerX = data.readFloat();
            markerY = data.readFloat();
            float left = data.readFloat(), top = data.readFloat();
            float right = data.readFloat(), bottom = data.readFloat();
            centerX = (left + right) / 2f;
            centerY = (top + bottom) / 2f;
            width = Math.max(.25f, right - left);
            height = Math.max(.25f, bottom - top);
            int rings = data.readUnsignedShort();
            for (int ring = 0; ring < rings; ring++) {
                int count = data.readUnsignedShort();
                for (int i = 0; i < count; i++) {
                    float x = data.readShort() * .01f, y = data.readShort() * .01f;
                    if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
                }
                path.close();
            }
        }
    }

    private static final class Geography {
        final Path world = new Path();
        final Map<String, Land> countries = new HashMap<>();
    }

    private static Geography readGeography(Context context) {
        if (geography != null) return geography;
        Geography loaded = new Geography();
        try (DataInputStream data = new DataInputStream(new BufferedInputStream(
                context.getResources().openRawResource(R.raw.countries)))) {
            int count = data.readUnsignedShort();
            for (int i = 0; i < count; i++) {
                String code = "" + (char) data.readUnsignedByte() + (char) data.readUnsignedByte();
                Land land = new Land(data);
                loaded.countries.put(code, land);
                loaded.world.addPath(land.path);
            }
        } catch (IOException error) {
            android.util.Log.w("xkitty", "Could not read the bundled map", error);
        }
        geography = loaded;
        return loaded;
    }

    private final Geography map;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix tileMatrix = new Matrix();
    private final BitmapShader dots;
    private final Paint edge = new Paint();
    private final float density;
    private Land region, highlighted;
    private boolean connected;
    private float x, y, scale = 1, horizontal = .64f, emphasis, pulse;
    private ValueAnimator flight, signal;

    CountryMap(Context context) {
        super(context);
        map = readGeography(context);
        density = getResources().getDisplayMetrics().density;
        int spacing = Math.max(3, Math.round(4.05f * density));
        Bitmap tile = Bitmap.createBitmap(spacing, spacing, Bitmap.Config.ARGB_8888);
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setColor(Color.WHITE);
        new Canvas(tile).drawCircle(spacing / 2f, spacing / 2f, 1.13f * density, dot);
        dots = new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void show(String country, boolean on) {
        Land next = map.countries.get(country);
        boolean arrived = on && (!connected || next != region);
        connected = on;
        if (next != region) {
            region = next;
            if (next != null) highlighted = next;
            if (getWidth() != 0 && getHeight() != 0) move(true);
        }
        if (arrived && next != null) animateSignal();
        invalidate();
    }

    private boolean animationsEnabled() {
        if (Build.VERSION.SDK_INT >= 26) return ValueAnimator.areAnimatorsEnabled();
        return Settings.Global.getFloat(getContext().getContentResolver(),
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0;
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        if (width > 0 && height > 0) {
            edge.setShader(new android.graphics.LinearGradient(width * .36f, 0, width * .58f, 0,
                    Color.TRANSPARENT, Color.WHITE, Shader.TileMode.CLAMP));
            edge.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN));
            move(false);
        }
    }

    private void move(boolean animated) {
        if (flight != null) flight.cancel();
        float targetX = region == null ? 16 : region.centerX;
        float targetY = region == null ? -54 : region.centerY;
        float targetScale = region == null ? getWidth() / 210f : Math.min(
                getWidth() * .54f / region.width, getHeight() * .91f / region.height);
        float targetHorizontal = region == null ? .66f : .775f;
        float targetEmphasis = region == null ? 0f : 1f;
        if (!animated || !animationsEnabled()) {
            x = targetX; y = targetY; scale = targetScale;
            horizontal = targetHorizontal; emphasis = targetEmphasis;
            invalidate();
            return;
        }
        float startX = x, startY = y, startScale = scale, startHorizontal = horizontal, startEmphasis = emphasis;
        double logZoom = Math.log(targetScale / startScale);
        flight = ValueAnimator.ofFloat(0, 1);
        flight.setDuration(region == null ? 360 : 560);
        flight.setInterpolator(FLIGHT);
        flight.addUpdateListener(value -> {
            float t = (float) value.getAnimatedValue();
            x = startX + (targetX - startX) * t;
            y = startY + (targetY - startY) * t;
            scale = (float) (startScale * Math.exp(logZoom * t));
            horizontal = startHorizontal + (targetHorizontal - startHorizontal) * t;
            emphasis = startEmphasis + (targetEmphasis - startEmphasis) * t;
            invalidate();
        });
        flight.start();
    }

    private void animateSignal() {
        if (signal != null) signal.cancel();
        pulse = 0;
        if (!animationsEnabled()) return;
        signal = ValueAnimator.ofFloat(1, 0);
        signal.setDuration(640);
        signal.addUpdateListener(value -> {
            pulse = (float) value.getAnimatedValue();
            invalidate();
        });
        signal.start();
    }

    @Override protected void onDraw(Canvas canvas) {
        float anchorX = getWidth() * horizontal, anchorY = getHeight() * .50f;
        if (emphasis > 0) canvas.saveLayer(0, 0, getWidth(), getHeight(), null);
        canvas.save();
        canvas.translate(anchorX, anchorY);
        canvas.scale(scale, scale);
        canvas.translate(-x, -y);
        tileMatrix.setScale(1f / scale, 1f / scale);
        dots.setLocalMatrix(tileMatrix);
        paint.setShader(dots);
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha((int) (75 - 39 * emphasis));
        canvas.drawPath(map.world, paint);
        if (highlighted != null && highlighted == map.countries.get("SE") && emphasis > 0) {
            paint.setAlpha((int) (emphasis * 126));
            canvas.drawPath(map.countries.get("NO").path, paint);
            canvas.drawPath(map.countries.get("FI").path, paint);
        }
        if (highlighted != null && emphasis > 0) {
            paint.setAlpha((int) (emphasis * 246));
            canvas.drawPath(highlighted.path, paint);
        }
        canvas.restore();
        paint.setShader(null);
        if (emphasis > 0) {
            canvas.save();
            canvas.translate((emphasis - 1f) * getWidth(), 0);
            canvas.drawRect(0, 0, 2f * getWidth(), getHeight(), edge);
            canvas.restore();
            canvas.restore();
        }

        if (region != null && emphasis > .08f) {
            float markerX = anchorX + (region.markerX - x) * scale;
            float markerY = anchorY + (region.markerY - y) * scale;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(.8f * density);
            for (int ring = 1; ring <= 3; ring++) {
                paint.setColor(Color.WHITE);
                paint.setAlpha((int) ((116 - 16 * ring) * emphasis));
                canvas.drawCircle(markerX, markerY, (8 + 9 * ring) * density, paint);
            }
            if (connected && pulse > 0) {
                paint.setColor(SkyArt.LIME);
                paint.setAlpha((int) (155 * pulse * emphasis));
                canvas.drawCircle(markerX, markerY, (8 + 34 * (1 - pulse)) * density, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(connected ? SkyArt.LIME : Color.WHITE);
            paint.setAlpha((int) ((connected ? 255 : 160) * emphasis));
            canvas.drawCircle(markerX, markerY, (connected ? 6.5f : 4.1f) * density, paint);
        }
    }
}
