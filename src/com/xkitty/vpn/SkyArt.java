package com.xkitty.vpn;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.View;

/** Scalable presentation artwork. All navigation and controls remain native accessible views. */
final class SkyArt {
    static final int SKY=0xff0099ff, PAPER=0xfffdfdfe, INK=0xff111923, RED=0xfff72103, LIME=0xffbdff56;
    /** Fit the actual slanted outline to its bounds, including the tip of the Y. */
    static final class Wordmark extends View {
        private final Path outline=new Path();
        private final RectF ink=new RectF();
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Wordmark(Context c){
            super(c);p.setColor(PAPER);p.setTypeface(SkyTypeface.display(c));p.setTextSize(100f);p.setTextSkewX(-.115f);
            p.getTextPath("XKITTY",0,6,0,0,outline);outline.computeBounds(ink,true);
            setContentDescription("xkitty");
        }
        @Override protected void onDraw(Canvas c) {
            if(ink.isEmpty())return;
            float scale=Math.min((getWidth()-2f)/ink.width(),(getHeight()-2f)/ink.height());
            c.save();c.translate((getWidth()-scale*ink.width())/2f,(getHeight()-scale*ink.height())/2f);
            c.scale(scale,scale);c.translate(-ink.left,-ink.top);c.drawPath(outline,p);c.restore();
        }
    }
    static final class Backdrop extends Drawable {
        final Paint p=new Paint();
        final Paint glow=new Paint();
        protected void onBoundsChange(Rect b) {
            if (b.height() <= 0) return;
            glow.setShader(new RadialGradient(b.width()*.57f,b.height()*.48f,b.height()*.43f,0x1952ebff,0x0052ebff,Shader.TileMode.CLAMP));
            p.setShader(new LinearGradient(0,b.top,0,b.bottom,
                new int[]{SKY,0xff02a7fe,0xff31c1fe,0xff61d1fd,0xffaae6fc,0xffdef4fe,0xfff6fafc,0xfff3f7fa},
                new float[]{0,.20f,.40f,.60f,.70f,.80f,.90f,1}, Shader.TileMode.CLAMP));
        }
        public void draw(Canvas c){c.drawRect(getBounds(),p);c.drawRect(getBounds(),glow);}
        public void setAlpha(int a){p.setAlpha(a);}
        public void setColorFilter(ColorFilter f){p.setColorFilter(f);}
        public int getOpacity(){return android.graphics.PixelFormat.OPAQUE;}
    }
    static final class Ticket extends Drawable {
        final float d;
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path outline=new Path();
        float seam;
        Ticket(Context c){d=c.getResources().getDisplayMetrics().density;}
        @Override protected void onBoundsChange(Rect b){
            float w=b.width(),h=b.height();seam=h-27*d;
            outline.reset();outline.setFillType(Path.FillType.EVEN_ODD);
            outline.addRoundRect(0,0,w,h,12*d,12*d,Path.Direction.CW);
            Path cuts=new Path();cuts.addCircle(0,seam,4.2f*d,Path.Direction.CW);cuts.addCircle(w,seam,4.2f*d,Path.Direction.CW);
            outline.op(cuts,Path.Op.DIFFERENCE);
        }
        public void draw(Canvas c){c.save();c.translate(getBounds().left,getBounds().top);p.setColor(PAPER);p.setPathEffect(null);p.setStyle(Paint.Style.FILL);c.drawPath(outline,p);p.setColor(0xffb5c3cb);p.setStrokeWidth(d);p.setPathEffect(new DashPathEffect(new float[]{3*d,4*d},0));c.drawLine(13*d,seam,getBounds().width()-13*d,seam,p);c.restore();}
        public void setAlpha(int a){p.setAlpha(a);} public void setColorFilter(ColorFilter f){p.setColorFilter(f);}
        public int getOpacity(){return android.graphics.PixelFormat.TRANSLUCENT;}
    }
    static final class Glyph extends View {
        final String icon;final int tint;final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Glyph(Context c,String which,int color){super(c);icon=which;tint=color;setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        void line(Canvas c,float...x){Path a=new Path();a.moveTo(x[0],x[1]);for(int i=2;i<x.length;i+=2)a.lineTo(x[i],x[i+1]);c.drawPath(a,p);}
        void stroke(float s){p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(s);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);}
        protected void onDraw(Canvas c){
            c.save();float side=Math.min(getWidth(),getHeight());
            c.translate((getWidth()-side)/2,(getHeight()-side)/2);c.scale(side/24,side/24);p.setColor(tint);p.setStyle(Paint.Style.FILL);
            switch(icon){
            case "home": {
                Drawable d=getResources().getDrawable(R.drawable.ic_vpn,getContext().getTheme()).mutate();d.setTint(tint);d.setBounds(0,0,24,24);d.draw(c);break;
            }
            case "servers":stroke(2.15f);c.rotate(22,12,12);c.drawCircle(12,12,9,p);c.drawOval(8,3,16,21,p);line(c,3,12,21,12);break;
            case "traffic":stroke(2.65f);line(c,7,4.5f,7,18.5f);line(c,3.2f,14.4f,7,18.5f,11,14.4f);line(c,17,19.5f,17,5.5f);line(c,13.2f,9.5f,17,5.5f,21,9.5f);break;
            case "sub": {Path a=new Path();a.moveTo(4.5f,6);a.quadTo(4.6f,4.1f,6.6f,3.7f);a.lineTo(16.6f,1.3f);a.quadTo(19,1,19.4f,4.8f);a.lineTo(7,4.8f);a.close();c.drawPath(a,p);a.reset();a.setFillType(Path.FillType.EVEN_ODD);a.addRoundRect(2,6.4f,22,20.8f,2.7f,2.7f,Path.Direction.CW);a.addRect(5.3f,10.6f,18.6f,13,Path.Direction.CW);a.addRect(5.3f,16.1f,10.4f,17.8f,Path.Direction.CW);c.drawPath(a,p);break;}
            case "plus":stroke(1.05f);c.drawCircle(12,12,10.9f,p);stroke(1.45f);line(c,12,8,12,16);line(c,8,12,16,12);break;
            case "add":stroke(1.9f);line(c,12,3,12,21);line(c,3,12,21,12);break;
            case "calendar":
                stroke(1.9f);
                c.drawRoundRect(3.5f,5.5f,20.5f,20.5f,3,3,p);
                line(c,7.5f,3.5f,7.5f,7.5f);line(c,16.5f,3.5f,16.5f,7.5f);
                line(c,4,10,20,10);line(c,8,15,11,15);
                break;
            case "storage":
                stroke(1.85f);c.drawOval(3,3,21,9,p);
                line(c,3,6,3,18);line(c,21,6,21,18);
                c.drawArc(3,9,21,15,0,180,false,p);c.drawArc(3,15,21,21,0,180,false,p);break;
            case "person":
                stroke(1.95f);c.drawCircle(12,6.6f,4,p);
                c.drawArc(4,13,20,28,180,180,false,p);break;
            case "power":
                stroke(2.1f);c.drawArc(3.5f,4.5f,20.5f,21.5f,-50,280,false,p);
                line(c,12,2,12,11);break;
            case "refresh":
                stroke(1.85f);c.drawArc(4,4,20,20,198,150,false,p);c.drawArc(4,4,20,20,18,150,false,p);
                line(c,20.5f,4.6f,20,10,14.7f,9.3f);line(c,3.5f,19.4f,4,14,9.3f,14.7f);break;
            case "gauge":
                stroke(1.7f);c.drawArc(2.4f,4,21.6f,22,157,226,false,p);
                line(c,12,13,16.3f,9);line(c,12,5,12,7);line(c,5.3f,8.5f,6.8f,10);break;
            case "check":
                stroke(2.1f);line(c,6,12,10,16,18,8);break;
            case "trash":
                stroke(1.8f);line(c,4,6,20,6);line(c,9,6,9,3,15,3,15,6);
                line(c,6,7,7,21,17,21,18,7);line(c,10,10,10,17);line(c,14,10,14,17);break;
            case "settings":
                stroke(1.65f);c.drawCircle(12,12,7.8f,p);c.drawCircle(12,12,3,p);
                for(int i=0;i<8;i++){line(c,12,2,12,4);c.rotate(45,12,12);}break;
            case "chrome":
                stroke(1.65f);c.drawCircle(12,12,9.3f,p);c.drawCircle(12,12,3.6f,p);
                line(c,12,8.4f,20.4f,8.4f);line(c,15,14,10.6f,21.2f);line(c,8.9f,13.8f,5.3f,6.3f);break;
            case "right":stroke(2);line(c,9,5,16,12,9,19);break;
            case "up":c.rotate(180,12,12);
            case "down":stroke(1.9f);line(c,12,3,12,21);line(c,5.5f,14.4f,12,21,18.5f,14.4f);break;
            }
            c.restore();
        }
    }
    static final class Power extends View {
        final boolean on,waiting;final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Power(Context c,boolean on,boolean waiting){super(c);this.on=on;this.waiting=waiting;setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        protected void onDraw(Canvas c){
            float s=Math.min(getHeight()/123f,getWidth()/123f);
            c.save();c.translate(getWidth()/2f,getHeight()/2f);c.scale(s,s);
            p.setStyle(Paint.Style.STROKE);p.setColor(0x9fffffff);p.setStrokeWidth(1);c.drawCircle(0,0,60,p);
            if(waiting){p.setColor(0xfffdfdfe);p.setStrokeWidth(2.2f);c.drawArc(-60,-60,60,60,((android.os.SystemClock.uptimeMillis()%1200)*.3f),83,false,p);postInvalidateDelayed(32);}
            p.setStyle(Paint.Style.FILL);p.setColor(on?0xff86b835:0xffce270d);c.drawCircle(0,2.4f,52,p);
            p.setColor(on?LIME:RED);c.drawCircle(0,-.8f,52,p);
            p.setColor(on?0xff18210e:PAPER);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(3.9f);p.setStrokeCap(Paint.Cap.ROUND);
            c.drawArc(-13.5f,-13,13.5f,15,309,282,false,p);c.drawLine(0,-18,0,-2.8f,p);c.restore();
        }
    }
}
