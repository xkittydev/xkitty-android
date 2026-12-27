package com.xkitty.vpn;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.TimeZone;

/** The bundled dashboard is local. Networking, credentials and VPN state stay native. */
public class DashboardActivity extends Activity {
    private static final int VPN_REQUEST=10, QR_REQUEST=12;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Store store;
    private WebView web;
    private boolean ready, resumed, started, autoOnCreate;
    private String pendingProfile="", notice="";
    private final Map<String,TcpLatency.Result> latency=new HashMap<>();
    private TcpLatency.Batch probes;
    private int remaining;
    private long knownUpdated;
    private final Runnable ticker=new Runnable(){
        private int ticks;
        @Override public void run(){
            // Changes arrive by broadcast. Keep a periodic full refresh for expiry and missed events.
            if(++ticks>=30){ticks=0;push();}
            else if(ready){
                TunnelService.State s=TunnelService.state();
                if(s.phase==TunnelService.Phase.ON){
                    TrafficMeter.Totals t=TunnelService.traffic();
                    long seconds=Math.max(0,SystemClock.elapsedRealtime()-s.started)/1000;
                    script("window.dashboardCounters("+seconds+","+(t==null?-1:t.received)+","+(t==null?-1:t.sent)+")");
                }
            }
            maybeEnableNotification();
            if(started) main.postDelayed(this,1000);
        }
    };
    private final BroadcastReceiver changes=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){
            if(SubscriptionUpdates.CHANGED.equals(intent.getAction()))notice="";
            push();maybeEnableNotification();
        }
    };

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        store=Store.get(this);knownUpdated=store.read().updatedAt;
        if(saved!=null)pendingProfile=saved.getString("pendingProfile","");
        autoOnCreate=saved==null&&autoConnect();
        getWindow().getDecorView().setSystemUiVisibility(0);
        getWindow().setStatusBarColor(0xff0b0c0f);
        getWindow().setNavigationBarColor(0xff0b0c0f);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if(Build.VERSION.SDK_INT>=29)getWindow().setNavigationBarContrastEnforced(false);
        FrameLayout root=new FrameLayout(this);
        root.setBackgroundColor(0xff0b0c0f);
        if(Build.VERSION.SDK_INT>=35)root.setOnApplyWindowInsetsListener((view,insets)->{
            android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            android.graphics.Insets ime=insets.getInsets(WindowInsets.Type.ime());
            view.setPadding(bars.left,bars.top,bars.right,Math.max(bars.bottom,ime.bottom));
            return insets;
        });
        web=new WebView(this);
        web.setBackgroundColor(0xff0b0c0f);web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebSettings settings=web.getSettings();
        settings.setJavaScriptEnabled(true);settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);
        settings.setBlockNetworkLoads(true);settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setDomStorageEnabled(false);
        web.addJavascriptInterface(new Bridge(),"XKitty");
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){return true;}
            @Override public boolean shouldOverrideUrlLoading(WebView view,String url){return true;}
            @Override public void onPageFinished(WebView view,String url){ready=true;push();}
        });
        root.addView(web,new FrameLayout.LayoutParams(-1,-1));setContentView(root);
        try(InputStream input=getResources().openRawResource(R.raw.dashboard);ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buffer=new byte[8192];int count;
            while((count=input.read(buffer))!=-1)out.write(buffer,0,count);
            web.loadDataWithBaseURL("https://dashboard.xkitty.invalid/",new String(out.toByteArray(),StandardCharsets.UTF_8),
                    "text/html","UTF-8",null);
        }catch(Exception error){throw new IllegalStateException("Dashboard resource is missing",error);}
    }

    @Override protected void onStart(){
        super.onStart();started=true;
        IntentFilter filter=new IntentFilter(TunnelService.CHANGED);
        filter.addAction(SubscriptionUpdates.CHANGED);
        filter.addAction(Intent.ACTION_DATE_CHANGED);filter.addAction(Intent.ACTION_TIME_CHANGED);
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(changes,filter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(changes,filter);
        SubscriptionUpdates.schedule(this);main.post(ticker);
    }
    @Override protected void onResume(){
        super.onResume();resumed=true;push();maybeEnableNotification();
        if(autoOnCreate){autoOnCreate=false;
            if(TunnelService.state().phase==TunnelService.Phase.OFF&&store.read().selected()!=null)connect(store.read().selected());
        }
    }
    @Override protected void onPause(){resumed=false;super.onPause();}
    @Override protected void onStop(){started=false;main.removeCallbacks(ticker);unregisterReceiver(changes);super.onStop();}
    @Override protected void onDestroy(){
        cancelProbes();ready=false;
        if(web!=null){web.removeJavascriptInterface("XKitty");web.destroy();web=null;}
        super.onDestroy();
    }
    @Override protected void onSaveInstanceState(Bundle bundle){
        bundle.putString("pendingProfile",pendingProfile);super.onSaveInstanceState(bundle);
    }
    @Override public void onBackPressed(){
        if(!ready){super.onBackPressed();return;}
        web.evaluateJavascript("window.dashboardBack()",value->{if("false".equals(value))super.onBackPressed();});
    }

    public final class Bridge {
        @JavascriptInterface public void command(String action,String value){
            if(action==null||value==null||value.length()>2*1024*1024)return;
            main.post(()->{if(!isFinishing()&&web!=null)handle(action,value);});
        }
    }
    private void handle(String action,String value){
        switch(action){
            case "ready": ready=true;push();break;
            case "power": power();break;
            case "select": select(value);break;
            case "ping": checkLatency();break;
            case "refresh": SubscriptionUpdates.refresh(this);break;
            case "import": importProfiles(value);break;
            case "clipboard": readClipboard();break;
            case "qr": startActivityForResult(new Intent(this,QrActivity.class),QR_REQUEST);break;
            case "russian": RoutingPreferences.setRussianDirect(this,Boolean.parseBoolean(value));push();break;
            case "chrome": RoutingPreferences.setPreferTcp(this,Boolean.parseBoolean(value));push();break;
            case "auto": getPreferences(MODE_PRIVATE).edit().putBoolean("autoconnect",Boolean.parseBoolean(value)).apply();push();break;
            case "notifications": openNotificationSettings();break;
            case "renew": openLink(store.read().pageUrl.isEmpty()?store.read().renewalUrl:store.read().pageUrl);break;
            case "support": openLink(store.read().supportUrl);break;
            case "remove": confirmRemove();break;
            case "diagnostics": new AlertDialog.Builder(this).setTitle("Диагностика VPN")
                    .setMessage("Состояние: "+TunnelService.state().phase+"\nПрофилей: "+store.read().profiles.size()+"\n"+
                            (TunnelService.state().error.isEmpty()?TunnelService.serverReachabilityNote():TunnelService.state().error))
                    .setPositiveButton("Закрыть",null).show();break;
            case "about": new AlertDialog.Builder(this).setTitle("xKitty VPN 2.0.2")
                    .setMessage("Android · Xray\nTCP-пинг · Автообновление подписки · Раздельная маршрутизация")
                    .setPositiveButton("Закрыть",null).show();break;
            case "stop": disconnect();break;
            default: break;
        }
    }
    private boolean autoConnect(){return getPreferences(MODE_PRIVATE).getBoolean("autoconnect",false);}
    private void importProfiles(String source){
        source=source.trim();
        if(source.isEmpty()){notice="Вставь ссылку или ключ сервера.";push();return;}
        if(SubscriptionUpdates.busy()){notice="Подписка уже обновляется.";push();return;}
        notice="";SubscriptionUpdates.importProfiles(this,source);push();
    }
    private void readClipboard(){
        ClipboardManager manager=getSystemService(ClipboardManager.class);
        ClipData clip=manager.getPrimaryClip();
        CharSequence value=clip!=null&&clip.getItemCount()>0?clip.getItemAt(0).getText():null;
        String text=value==null||value.length()>2*1024*1024?"":value.toString();
        script("window.dashboardClipboard("+JSONObject.quote(text)+")");
    }
    private void power(){
        TunnelService.Phase phase=TunnelService.state().phase;
        if(phase==TunnelService.Phase.ON||phase==TunnelService.Phase.STARTING){disconnect();return;}
        if(phase==TunnelService.Phase.PAUSED){
            startService(new Intent(this,TunnelService.class).setAction(TunnelService.RESUME));return;
        }
        if(phase==TunnelService.Phase.STOPPING)return;
        Profile selected=store.read().selected();
        if(selected==null){script("window.dashboardImport()");return;}
        connect(selected);
    }
    private Profile find(String id){
        for(Profile profile:store.read().profiles)if(profile.id.equals(id))return profile;
        return null;
    }
    private void select(String id){
        Profile p=find(id);if(p==null)return;
        store.select(p);
        TunnelService.State state=TunnelService.state();
        if((state.phase==TunnelService.Phase.ON||state.phase==TunnelService.Phase.STARTING)&&!id.equals(state.profileId))connect(p);
        else if(state.phase==TunnelService.Phase.PAUSED&&!id.equals(state.profileId))disconnect();
        push();
    }
    private void connect(Profile profile){
        if(!pendingProfile.isEmpty())return;
        Intent permission=VpnService.prepare(this);
        if(permission!=null){pendingProfile=profile.id;startActivityForResult(permission,VPN_REQUEST);}
        else launch(profile);
    }
    private void launch(Profile p){
        notice="";
        Intent command=new Intent(this,TunnelService.class).setAction(TunnelService.START)
                .putExtra("profile",p.id).putExtra("name",p.name);
        if(Build.VERSION.SDK_INT>=26)startForegroundService(command);else startService(command);
    }
    private void disconnect(){
        TunnelService.Phase phase=TunnelService.state().phase;
        if(phase==TunnelService.Phase.ON||phase==TunnelService.Phase.STARTING||phase==TunnelService.Phase.PAUSED)
            startService(new Intent(this,TunnelService.class).setAction(TunnelService.STOP));
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode==QR_REQUEST){
            if(resultCode==RESULT_OK&&data!=null){String result=data.getStringExtra("result");if(result!=null)importProfiles(result);}
            return;
        }
        if(requestCode!=VPN_REQUEST)return;
        String id=pendingProfile;pendingProfile="";
        Profile p=find(id);
        if(resultCode==RESULT_OK&&p!=null)launch(p);
        else{notice="Для подключения нужно разрешить VPN в Android.";push();}
    }
    private void checkLatency(){
        if(probes!=null){cancelProbes();push();return;}
        ArrayList<Profile> profiles=new ArrayList<>(store.read().profiles);
        if(profiles.isEmpty())return;
        latency.clear();remaining=profiles.size();
        probes=TcpLatency.run(profiles,main::post,(id,result)->{
            latency.put(id,result);if(--remaining<=0){probes=null;notice="Замеры завершены";}
            push();
        });
        notice="";push();
    }
    private void cancelProbes(){if(probes!=null)probes.cancel();probes=null;remaining=0;}
    private void confirmRemove(){
        new AlertDialog.Builder(this).setTitle("Удалить подписку?")
          .setMessage("Сохранённые профили будут удалены. Активный VPN отключится.")
          .setNegativeButton("Отмена",null).setPositiveButton("Удалить",(dialog,which)->{
            disconnect();cancelProbes();latency.clear();SubscriptionUpdates.remove(this);notice="";push();
          }).show();
    }
    private void openLink(String url){
        if(url.isEmpty()){notice="Провайдер не указал ссылку.";push();return;}
        try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE));}
        catch(Exception ignored){notice="Нет приложения для открытия ссылки.";push();}
    }
    private void maybeEnableNotification(){
        if(!resumed||Build.VERSION.SDK_INT<33||TunnelService.state().phase!=TunnelService.Phase.ON||
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)return;
        if(getPreferences(MODE_PRIVATE).getBoolean("askedNotifications",false))return;
        getPreferences(MODE_PRIVATE).edit().putBoolean("askedNotifications",true).apply();
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},11);
    }
    private void openNotificationSettings(){
        try{startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));}
        catch(Exception ignored){startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",getPackageName(),null)));}
    }
    private void script(String javascript){if(ready&&web!=null)web.evaluateJavascript(javascript,null);}
    private void push(){
        if(!ready||web==null)return;
        try{
            Store.Snapshot data=store.read();
            if(data.updatedAt!=knownUpdated){knownUpdated=data.updatedAt;cancelProbes();latency.clear();}
            TunnelService.State state=TunnelService.state();
            JSONArray list=new JSONArray();
            for(Profile profile:data.profiles){
                ProfilePresentation p=new ProfilePresentation(profile);
                TcpLatency.Result result=latency.get(profile.id);
                list.put(Profile.object("id",profile.id,"name",p.name,"mark",p.mark,"detail",p.detail,"location",p.location,
                    "latency",result==null?"":result.status.name(),"millis",result==null?-1:result.millis));
            }
            Profile active=TunnelService.connectedProfile();
            Profile selected=data.selected();
            String id=selected==null?"":selected.id;
            JSONObject shown=null;
            if(active!=null&&(state.phase==TunnelService.Phase.ON||state.phase==TunnelService.Phase.PAUSED)){
                id=active.id;
                ProfilePresentation p=new ProfilePresentation(active);
                shown=Profile.object("id",active.id,"name",p.name,"mark",p.mark,"detail",p.detail,"location",p.location);
            }
            long elapsed=state.phase==TunnelService.Phase.ON?Math.max(0,SystemClock.elapsedRealtime()-state.started):
                    state.phase==TunnelService.Phase.PAUSED?state.elapsedAtPause:0;
            TrafficMeter.Totals totals=TunnelService.traffic();
            SubscriptionExpiry expiry=SubscriptionExpiry.describe(data.expiresAt,System.currentTimeMillis(),TimeZone.getDefault());
            String msg=!state.error.isEmpty()?state.error:!notice.isEmpty()?notice:store.readFailed()?
                    "Сохранённые профили не читаются. Добавь подписку повторно.":SubscriptionUpdates.message();
            JSONObject output=Profile.object("profiles",list,"selected",id,"shown",shown==null?JSONObject.NULL:shown,"phase",state.phase.name(),
                    "activeName",active==null?"":active.name,"elapsed",elapsed/1000,
                    "received",totals==null?-1:totals.received,"sent",totals==null?-1:totals.sent,
                    "subscription",!data.url.isEmpty(),"expiresAt",data.expiresAt,"expiryTitle",expiry.title,
                    "expiryDetail",expiry.detail,"expiryTone",expiry.tone.name(),"updated",data.updatedAt,
                    "upload",data.upload,"download",data.download,"total",data.total,
                    "renew",!data.pageUrl.isEmpty()||!data.renewalUrl.isEmpty(),"support",!data.supportUrl.isEmpty(),
                    "busy",SubscriptionUpdates.busy(),"pinging",probes!=null,
                    "russian",RoutingPreferences.russianDirect(this),"chrome",RoutingPreferences.preferTcp(this),
                    "auto",autoConnect(),"notifications",getSystemService(NotificationManager.class).areNotificationsEnabled(),
                    "message",msg,"reachability",TunnelService.serverReachabilityNote());
            script("window.dashboardState("+output.toString()+")");
        }catch(Exception ignored){/* A later tick retries transient view/state failures. */}
    }
}
