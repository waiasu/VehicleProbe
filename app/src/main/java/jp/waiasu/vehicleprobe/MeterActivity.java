package jp.waiasu.vehicleprobe;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

/** Full-screen read-only instrument mode. The existing foreground service owns acquisition/logging. */
public final class MeterActivity extends Activity {
    private final Handler main=new Handler(Looper.getMainLooper());
    private MonitorService service;
    private MeterView meter;
    private boolean bound,visible;

    private final ServiceConnection connection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder binder){
            service=((MonitorService.LocalBinder)binder).service();
            refresh();
        }
        @Override public void onServiceDisconnected(ComponentName name){
            service=null;
            refresh();
        }
    };
    private final Runnable repaint=new Runnable(){
        @Override public void run(){
            if(!visible)return;
            refresh();
            main.postDelayed(this,100);
        }
    };

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        Window w=getWindow();
        w.setDecorFitsSystemWindows(false);
        w.setStatusBarColor(Color.BLACK);
        w.setNavigationBarColor(Color.BLACK);
        WindowManager.LayoutParams params=w.getAttributes();
        params.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        w.setAttributes(params);
        meter=new MeterView(this,()->{
            if(service!=null&&service.armAcceleration())refresh();
        });
        if(state!=null)meter.setPage(state.getInt("meterPage",0));
        // The projection layout uses the whole available window, including cutouts.
        meter.setPadding(0,0,0,0);
        setContentView(meter);
        immersive();
    }
    private void immersive(){
        WindowInsetsController controller=getWindow().getInsetsController();
        if(controller!=null){
            controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsets.Type.systemBars());
        }
    }
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(focus)immersive();
    }
    @Override protected void onSaveInstanceState(Bundle state){
        if(meter!=null)state.putInt("meterPage",meter.page());
        super.onSaveInstanceState(state);
    }
    @Override public void onConfigurationChanged(Configuration config){
        super.onConfigurationChanged(config);
        immersive();
        if(meter!=null)meter.invalidate();
    }
    @Override protected void onStart(){
        super.onStart();
        visible=true;
        // Unlike MainActivity, this screen cannot choose a CCU, so it doesn't claim
        // the scan-selection UI or change the service's acquisition settings.
        bound=bindService(new Intent(this,MonitorService.class),connection,BIND_AUTO_CREATE);
        main.post(repaint);
    }
    @Override protected void onStop(){
        visible=false;
        main.removeCallbacks(repaint);
        if(bound){unbindService(connection);bound=false;}
        service=null;
        refresh();
        super.onStop();
    }
    private void refresh(){
        if(meter!=null)meter.update(service==null?MeterValues.EMPTY:service.meterValues(),
                service==null?AccelerationRuns.Snapshot.EMPTY:service.accelerationSnapshot(),service!=null&&service.canArmAcceleration());
    }
}
