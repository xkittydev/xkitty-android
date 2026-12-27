package com.xkitty.vpn;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

final class DashboardArt extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean connected;

    DashboardArt(Context context, boolean connected) {
        super(context);
        this.connected = connected;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onDraw(Canvas canvas) {
        float s = Math.min(getWidth() / 276f, getHeight() / 164f);
        canvas.save();
        canvas.translate((getWidth() - 276 * s) / 2f, (getHeight() - 164 * s) / 2f);
        canvas.scale(s, s);

        p.setColor(0x224ED6B1);
        p.setStrokeWidth(1);
        for (int x = 56; x <= 220; x += 16) {
            for (int y = 10; y <= 154; y += 16) canvas.drawCircle(x, y, 0.75f, p);
        }
        p.setStyle(Paint.Style.STROKE);
        for (int radius : new int[]{49, 64, 78}) {
            p.setColor(radius == 78 ? 0x296AD9A7 : 0x416AD9A7);
            canvas.drawCircle(138, 82, radius, p);
        }
        canvas.save();
        canvas.rotate(-21, 138, 82);
        RectF orbit = new RectF(29, 47, 247, 117);
        p.setColor(0x627CCCA9);
        canvas.drawArc(orbit, 207, 321, false, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(connected ? 0xFFE0F795 : 0xFF8FCAA9);
        canvas.drawCircle(226, 103, 3.6f, p);
        p.setColor(0xFF3C8369);
        canvas.drawCircle(54, 60, 2.5f, p);
        canvas.restore();
        spark(canvas, 43, 107, 6, 0xFFA2BA82);
        spark(canvas, 222, 42, 4, 0xFF82AF91);

        p.setShader(new LinearGradient(111, 32, 167, 133,
                connected ? 0xFFF0FCC1 : 0xFFE6F5C2, connected ? 0xFFB5E382 : 0xFFB4DB9E,
                Shader.TileMode.CLAMP));
        Path cat = new Path();
        cat.moveTo(98, 68);
        cat.lineTo(102, 39);
        cat.quadTo(103, 34, 108, 38);
        cat.lineTo(128, 52);
        cat.quadTo(138, 49, 148, 52);
        cat.lineTo(168, 38);
        cat.quadTo(173, 34, 174, 39);
        cat.lineTo(178, 68);
        cat.quadTo(186, 78, 185, 91);
        cat.cubicTo(184, 110, 169, 123, 138, 126);
        cat.cubicTo(107, 123, 92, 110, 91, 91);
        cat.quadTo(90, 78, 98, 68);
        cat.close();
        canvas.drawPath(cat, p);
        p.setShader(null);

        p.setColor(0xFF81A86C);
        Path leftEar = new Path();
        leftEar.moveTo(107, 48);
        leftEar.lineTo(119, 57);
        leftEar.lineTo(105, 65);
        leftEar.close();
        canvas.drawPath(leftEar, p);
        canvas.save();
        canvas.scale(-1, 1, 138, 82);
        canvas.drawPath(leftEar, p);
        canvas.restore();

        p.setColor(0xFF264D3A);
        p.setStrokeWidth(3.2f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStyle(Paint.Style.STROKE);
        canvas.drawArc(new RectF(107, 82, 125, 96), 205, 130, false, p);
        canvas.drawArc(new RectF(151, 82, 169, 96), 205, 130, false, p);
        canvas.drawPath(mouth(), p);
        p.setStyle(Paint.Style.FILL);
        Path nose = new Path();
        nose.moveTo(133, 93);
        nose.quadTo(138, 91, 143, 93);
        nose.quadTo(144, 95, 138, 99);
        nose.quadTo(132, 95, 133, 93);
        canvas.drawPath(nose, p);
        p.setColor(Color.argb(110, 89, 134, 83));
        canvas.drawCircle(109, 96, 1.4f, p);
        canvas.drawCircle(167, 96, 1.4f, p);
        canvas.restore();
    }

    private Path mouth() {
        Path path = new Path();
        path.moveTo(138, 99);
        path.quadTo(136, 105, 131, 103);
        path.moveTo(138, 99);
        path.quadTo(140, 105, 145, 103);
        return path;
    }

    private void spark(Canvas canvas, float x, float y, float radius, int color) {
        p.setColor(color);
        p.setStrokeWidth(1.2f);
        canvas.drawLine(x - radius, y, x + radius, y, p);
        canvas.drawLine(x, y - radius, x, y + radius, p);
    }
}