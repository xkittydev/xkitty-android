package com.xkitty.vpn;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.Build;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.RGBLuminanceSource;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** QR codes are decoded on the device. Neither camera frames nor images are uploaded. */
@SuppressWarnings("deprecation")
public final class QrActivity extends Activity implements SurfaceHolder.Callback {
    private static final int CAMERA_REQUEST=20,IMAGE_REQUEST=21;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private SurfaceView surface;
    private TextView message;
    private Camera camera;
    private boolean resumed,created,finished;

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(0xff0b0c0f);
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(18),dp(16),dp(18),dp(20));
        root.setBackgroundColor(0xff0b0c0f);
        if(Build.VERSION.SDK_INT>=35)root.setOnApplyWindowInsetsListener((view,insets)->{
            android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            view.setPadding(dp(18)+bars.left,dp(16)+bars.top,dp(18)+bars.right,dp(20)+bars.bottom);
            return insets;
        });
        TextView title=new TextView(this);title.setText("Импорт QR-кода");
        title.setTextColor(Color.WHITE);title.setTextSize(25);title.setPadding(0,0,0,dp(14));
        root.addView(title);
        FrameLayout viewfinder=new FrameLayout(this);
        viewfinder.setBackgroundColor(0xff12151b);
        surface=new SurfaceView(this);surface.getHolder().addCallback(this);
        viewfinder.addView(surface,new FrameLayout.LayoutParams(-1,-1));
        viewfinder.addView(new Frame(this),new FrameLayout.LayoutParams(-1,-1));
        root.addView(viewfinder,new LinearLayout.LayoutParams(-1,0,1));
        message=new TextView(this);message.setText("Поместите QR-код подписки в рамку.");
        message.setTextColor(0xffbec6d3);message.setTextSize(14);message.setGravity(Gravity.CENTER);
        message.setPadding(0,dp(14),0,dp(12));root.addView(message);
        Button image=new Button(this);image.setText("Выбрать QR из галереи");
        image.setOnClickListener(v->{
            Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
            try{startActivityForResult(picker,IMAGE_REQUEST);}catch(Exception e){message.setText("Галерея недоступна.");}
        });root.addView(image);
        Button close=new Button(this);close.setText("Отмена");close.setOnClickListener(v->finish());root.addView(close);
        setContentView(root);
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.CAMERA},CAMERA_REQUEST);
    }
    @Override protected void onResume(){super.onResume();resumed=true;startCamera();}
    @Override protected void onPause(){resumed=false;releaseCamera();super.onPause();}
    @Override protected void onDestroy(){releaseCamera();worker.shutdownNow();super.onDestroy();}
    @Override public void surfaceCreated(SurfaceHolder holder){created=true;startCamera();}
    @Override public void surfaceChanged(SurfaceHolder holder,int format,int width,int height){startCamera();}
    @Override public void surfaceDestroyed(SurfaceHolder holder){created=false;releaseCamera();}
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results){
        super.onRequestPermissionsResult(code,permissions,results);
        if(code==CAMERA_REQUEST){if(results.length>0&&results[0]==PackageManager.PERMISSION_GRANTED)startCamera();
            else message.setText("Разрешите камеру или выберите QR из галереи.");}
    }
    private void startCamera(){
        if(!resumed||!created||finished||camera!=null||checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)return;
        try{
            camera=Camera.open();
            Camera.Parameters params=camera.getParameters();
            if(params.getSupportedFocusModes()!=null&&params.getSupportedFocusModes().contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)){
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
                camera.setParameters(params);
            }
            camera.setDisplayOrientation(90);
            camera.setPreviewDisplay(surface.getHolder());camera.startPreview();requestFrame();
        }catch(Exception e){releaseCamera();message.setText("Камера недоступна. Выберите QR из галереи.");}
    }
    private void requestFrame(){
        if(camera==null||finished||!resumed)return;
        try{camera.setOneShotPreviewCallback((data,source)->{
            Camera.Size size=source.getParameters().getPreviewSize();
            byte[] copy=data.clone();
            worker.execute(()->{
                String result=QrDecoder.decode(new PlanarYUVLuminanceSource(copy,size.width,size.height,0,0,size.width,size.height,false));
                runOnUiThread(()->{
                    if(result!=null&&resumed)accept(result);
                    else if(resumed&&!finished)surface.postDelayed(this::requestFrame,130);
                });
            });
        });}catch(RuntimeException ignored){}
    }
    private void releaseCamera(){
        Camera old=camera;camera=null;
        if(old!=null){try{old.setPreviewCallback(null);old.stopPreview();}catch(RuntimeException ignored){}old.release();}
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code!=IMAGE_REQUEST||result!=RESULT_OK||data==null||data.getData()==null)return;
        final android.net.Uri uri=data.getData();
        worker.execute(()->{
            String decoded=null;
            try{
                BitmapFactory.Options options=new BitmapFactory.Options();options.inJustDecodeBounds=true;
                try(InputStream in=getContentResolver().openInputStream(uri)){BitmapFactory.decodeStream(in,null,options);}
                options.inSampleSize=1;while(Math.max(options.outWidth,options.outHeight)/options.inSampleSize>2200)options.inSampleSize*=2;
                options.inJustDecodeBounds=false;
                Bitmap bitmap;
                try(InputStream in=getContentResolver().openInputStream(uri)){bitmap=BitmapFactory.decodeStream(in,null,options);}
                if(bitmap!=null){
                    int w=bitmap.getWidth(),h=bitmap.getHeight();int[] pixels=new int[w*h];
                    bitmap.getPixels(pixels,0,w,0,0,w,h);bitmap.recycle();
                    decoded=QrDecoder.decode(new RGBLuminanceSource(w,h,pixels));
                }
            }catch(Exception ignored){}
            String resultText=decoded;
            runOnUiThread(()->{if(resultText!=null)accept(resultText);else message.setText("QR-код не найден. Попробуйте другое изображение.");});
        });
    }
    private void accept(String value){
        if(finished||isFinishing())return;
        if(value==null||value.trim().isEmpty()||value.length()>2*1024*1024){message.setText("QR-код не содержит подходящей подписки.");return;}
        finished=true;releaseCamera();
        setResult(RESULT_OK,new Intent().putExtra("result",value));finish();
    }
    private int dp(int size){return Math.round(size*getResources().getDisplayMetrics().density);}
    private static final class Frame extends View{
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        Frame(Context context){super(context);}
        @Override protected void onDraw(Canvas canvas){
            float w=getWidth(),h=getHeight(),side=Math.min(w,h)*.70f;
            float l=(w-side)/2,t=(h-side)/2,r=l+side,b=t+side,arm=side*.16f;
            paint.setColor(0xff8ca9ff);paint.setStrokeWidth(3*getResources().getDisplayMetrics().density);
            canvas.drawLine(l,t,l+arm,t,paint);canvas.drawLine(l,t,l,t+arm,paint);
            canvas.drawLine(r,t,r-arm,t,paint);canvas.drawLine(r,t,r,t+arm,paint);
            canvas.drawLine(l,b,l+arm,b,paint);canvas.drawLine(l,b,l,b-arm,paint);
            canvas.drawLine(r,b,r-arm,b,paint);canvas.drawLine(r,b,r,b-arm,paint);
        }
    }
}
