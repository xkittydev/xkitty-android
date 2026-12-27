package com.xkitty.vpn;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Circular country markers, independent of installed emoji artwork for known locations. */
final class ServerFlag extends View {
    private final String mark;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    ServerFlag(Context c, String mark) {
        super(c); this.mark=mark;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        float side = Math.min(getWidth(), getHeight());
        c.save(); c.translate((getWidth()-side)/2, (getHeight()-side)/2); c.scale(side/32,side/32);
        Path circle = new Path(); circle.addCircle(16,16,15, Path.Direction.CW);
        c.clipPath(circle);
        switch(mark) {
            case "NL": stripes(c,0xffae1c28,0xffffffff,0xff21468b); break;
            case "RU": stripes(c,0xffffffff,0xff0039a6,0xffd52b1e); break;
            case "DE": stripes(c,0xff202222,0xffdd171f,0xffffce00); break;
            case "SE": cross(c,0xff006aa7,0xffffcd00); break;
            case "FI": cross(c,0xffffffff,0xff003580); break;
            case "AUTO":
                c.drawColor(0xffddf7b0); color(0xff223414);
                Path bolt = new Path();
                bolt.moveTo(18.5f, 4); bolt.lineTo(8, 18);
                bolt.lineTo(14.5f, 18); bolt.lineTo(13, 28);
                bolt.lineTo(24, 13); bolt.lineTo(17, 13);
                bolt.close(); c.drawPath(bolt, p); break;
            default:
                c.drawColor(0xffe6f4fb);
                if(mark.length()==2) {
                    int[] codes={0x1f1e6+mark.charAt(0)-'A',0x1f1e6+mark.charAt(1)-'A'};
                    color(0xff24506c);p.setTextAlign(Paint.Align.CENTER);p.setTextSize(25);
                    c.drawText(new String(codes,0,2),16,16-(p.descent()+p.ascent())/2,p);
                } else {
                    stroke(0xff246589,1.7f);
                    c.drawCircle(16,16,9,p); c.drawOval(new RectF(12,7,20,25),p);
                    c.drawLine(7,16,25,16,p);
                }
        }
        stroke(0x231b3342,1); c.drawCircle(16,16,14.6f,p);
        c.restore();
    }
    private void color(int c){p.setColor(c);p.setStyle(Paint.Style.FILL);}
    private void stroke(int c,float w){p.setColor(c);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(w);}
    private void stripes(Canvas c,int a,int b,int d){
        c.drawColor(b);color(a);c.drawRect(0,0,32,11,p);color(d);c.drawRect(0,21,32,32,p);
    }
    private void cross(Canvas c,int bg,int fg){
        c.drawColor(bg);color(fg);c.drawRect(9,0,14,32,p);c.drawRect(0,13,32,18,p);
    }
}
