package jp.waiasu.vehicleprobe;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.*;

/** UI only; closing the Activity never owns or stops the connected-device service. */
public final class MainActivity extends Activity {
    private static final int BG=0xff101820,SURFACE=0xff1a2732,BORDER=0xff344955,FG=0xffe8f1f4,
        MUTED=0xffa5b8c3,MINT=0xff7ce4c6,WARN=0xffffc48b,STALE=0xff71828e;
    private static final int REQ_BT=23;
    static final String OPEN_MONITOR="jp.waiasu.vehicleprobe.OPEN_MONITOR_SETTINGS";
    private static final String AUTO_START="autoStartMeter";
    private final Handler handler=new Handler(Looper.getMainLooper());
    private MonitorService service;
    private boolean bound,visible,resumed,startPending,showConsole,autoLaunchPending,autoMeterAfterStart;
    private Button start,forget,share,logToggle;
    private TextView status,detail,selected,signal,stats,last,console;
    private LinearLayout candidates;
    private final TextView[] values=new TextView[MonitorValues.LABELS.length];
    private final TextView[] units=new TextView[MonitorValues.LABELS.length];
    private final Button[] intervalButtons=new Button[3];
    private final int[] intervals={1000,500,100};
    private String candidateKey="",lastConsole="";
    private final ServiceConnection connection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName n,IBinder b){service=((MonitorService.LocalBinder)b).service();service.setUiVisible(visible);render();maybeAutoStart();}
        @Override public void onServiceDisconnected(ComponentName n){service=null;render();}
    };
    private final Runnable repaint=new Runnable(){
        @Override public void run(){if(!visible)return;render();maybeAutoStart();handler.postDelayed(this,100);}
    };
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        // Only a fresh task root may auto-start. Resume, recreation and the notification
        // settings shortcut must not override the user\u0027s current screen or STOP action.
        autoLaunchPending=AutoStartPolicy.shouldArm(state!=null,isTaskRoot(),OPEN_MONITOR.equals(getIntent().getAction()),getPreferences(MODE_PRIVATE).getBoolean(AUTO_START,false));
        buildUI();
    }
    @Override protected void onStart(){
        super.onStart();visible=true;bound=bindService(new Intent(this,MonitorService.class),connection,BIND_AUTO_CREATE);
        handler.post(repaint);
    }
    @Override protected void onResume(){super.onResume();resumed=true;maybeAutoStart();}
    @Override protected void onPause(){resumed=false;super.onPause();}
    @Override protected void onStop(){
        visible=false;handler.removeCallbacks(repaint);
        if(service!=null)service.setUiVisible(false);if(bound){unbindService(connection);bound=false;}service=null;super.onStop();
    }
    private int dp(float x){return Math.round(x*getResources().getDisplayMetrics().density);}
    private TextView text(String s,float size,int color){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);return t;}
    private LinearLayout vertical(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private GradientDrawable background(int color,int border,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));if(border!=0)d.setStroke(dp(1),border);return d;
    }
    private Button button(String s,Runnable r){
        return UiButtons.make(this,s,r);
    }
    private void addGap(LinearLayout parent,int n){View v=new View(this);parent.addView(v,new LinearLayout.LayoutParams(-1,dp(n)));}
    private void addCard(LinearLayout body,LinearLayout card){
        card.setBackground(background(SURFACE,BORDER,12));card.setPadding(dp(12),dp(10),dp(12),dp(10));
        body.addView(card,new LinearLayout.LayoutParams(-1,-2));addGap(body,8);
    }
    private void heading(LinearLayout parent,String label){
        TextView t=text(label,16,FG);t.setTypeface(null,Typeface.BOLD);parent.addView(t);addGap(parent,5);
    }
    private void buildUI(){
        LinearLayout root=vertical();root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v,i)->{
            android.graphics.Insets in=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(in.left,in.top,in.right,in.bottom);return i;
        });
        LinearLayout header=vertical();header.setPadding(dp(14),dp(9),dp(14),dp(5));
        LinearLayout controls=row();start=button("START",this::toggle);share=button("診断ZIP",this::export);
        controls.addView(start,new LinearLayout.LayoutParams(0,-2,2));controls.addView(share,new LinearLayout.LayoutParams(0,-2,1));header.addView(controls);
        LinearLayout autoRow=row();autoRow.setPadding(dp(4),dp(2),dp(4),dp(2));autoRow.setMinimumHeight(dp(44));
        LinearLayout autoLabels=vertical();autoLabels.addView(text("AUTO START",14,FG));
        autoLabels.addView(text("起動時に自動接続・メーター表示",12,MUTED));
        autoRow.addView(autoLabels,new LinearLayout.LayoutParams(0,-2,1));
        Switch auto=new Switch(this);auto.setContentDescription("AUTO START：起動時に自動接続・メーター表示");
        auto.setChecked(getPreferences(MODE_PRIVATE).getBoolean(AUTO_START,false));
        auto.setOnCheckedChangeListener((button,enabled)->{
            cancelAutoLaunch();getPreferences(MODE_PRIVATE).edit().putBoolean(AUTO_START,enabled).apply();
        });
        autoRow.addView(auto,new LinearLayout.LayoutParams(-2,-2));
        autoRow.setOnClickListener(v->auto.toggle());header.addView(autoRow);
        LinearLayout displayModes=row();
        displayModes.addView(button("LOG VIEWER",()->{cancelAutoLaunch();startActivity(new Intent(this,LogViewerActivity.class));}),new LinearLayout.LayoutParams(0,-2,1));
        displayModes.addView(button("METER MODE",()->{cancelAutoLaunch();openMeter();}),new LinearLayout.LayoutParams(0,-2,1));
        header.addView(displayModes);
        status=text("サービス準備中",18,MINT);status.setTypeface(null,Typeface.BOLD);header.addView(status);
        detail=text("",12,WARN);header.addView(detail);
        root.addView(header);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(false);
        LinearLayout body=vertical();body.setPadding(dp(12),dp(4),dp(12),dp(16));scroll.addView(body);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));

        LinearLayout card=vertical();heading(card,"車両接続");
        selected=text("車両未選択",14,FG);selected.setTypeface(null,Typeface.BOLD);card.addView(selected);
        signal=text("RSSI —",13,MUTED);card.addView(signal);
        candidates=vertical();card.addView(candidates);
        LinearLayout actions=row();forget=button("車両変更",()->{if(service!=null)service.forgetVehicle();render();});
        Button bluetooth=button("Bluetooth設定",()->startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        actions.addView(forget,new LinearLayout.LayoutParams(0,-2,1));actions.addView(bluetooth,new LinearLayout.LayoutParams(0,-2,1));card.addView(actions);
        addCard(body,card);

        card=vertical();heading(card,"取得周期");
        LinearLayout modes=row();
        for(int i=0;i<intervals.length;i++){
            final int ms=intervals[i];
            intervalButtons[i]=button(ms+" ms",()->{if(service!=null)service.setInterval(ms);render();});
            modes.addView(intervalButtons[i],new LinearLayout.LayoutParams(0,-2,1));
        }
        card.addView(modes);stats=text("",12,MUTED);card.addView(stats);addCard(body,card);

        card=vertical();heading(card,"車両データ");
        last=text("未取得",12,MUTED);card.addView(last);addGap(card,3);
        for(int i=0;i<values.length;i++){
            LinearLayout line=row();line.setMinimumHeight(dp(37));line.setPadding(dp(1),dp(3),dp(1),dp(3));
            TextView label=text(MonitorValues.LABELS[i],14,FG);
            line.addView(label,new LinearLayout.LayoutParams(0,-2,1));
            values[i]=text("—",17,STALE);values[i].setTypeface(Typeface.MONOSPACE,Typeface.BOLD);values[i].setGravity(Gravity.END);
            line.addView(values[i],new LinearLayout.LayoutParams(-2,-2));
            units[i]=text(MonitorValues.UNITS[i],12,STALE);units[i].setGravity(Gravity.END);
            if(!MonitorValues.UNITS[i].isEmpty()){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(43),-2);p.leftMargin=dp(3);line.addView(units[i],p);}
            card.addView(line);
            if(i!=values.length-1){View divider=new View(this);divider.setBackgroundColor(0xff34444f);card.addView(divider,new LinearLayout.LayoutParams(-1,dp(1)));}
        }
        TextView note=text("噴射時間・ISC開度の単位、燃料補正率と状態コードは実車ログに基づく推定仕様。",11,MUTED);
        addGap(card,5);card.addView(note);addCard(body,card);

        card=vertical();heading(card,"診断");
        
        logToggle=button("接続ログを表示",()->{showConsole=!showConsole;render();});card.addView(logToggle);
        console=text("",11,MUTED);console.setTypeface(Typeface.MONOSPACE);console.setTextIsSelectable(true);card.addView(console);
        card.addView(text("ログ上限16MB / 最古のログから削除",12,MUTED));
        addCard(body,card);

        card=vertical();heading(card,"About");
        LinearLayout aboutTitle=row();TextView name=text("Vehicle Probe",23,FG);name.setTypeface(null,Typeface.BOLD);
        aboutTitle.addView(name,new LinearLayout.LayoutParams(0,-2,1));
        aboutTitle.addView(text(versionName(),13,MINT));card.addView(aboutTitle);addGap(card,5);
        TextView source=text("github.com/waiasu/VehicleProbe",14,MINT);
        source.setPaintFlags(source.getPaintFlags()|android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        source.setMinHeight(dp(44));source.setGravity(Gravity.CENTER_VERTICAL);
        source.setOnClickListener(v->{
            try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/waiasu/VehicleProbe")));}
            catch(ActivityNotFoundException e){Toast.makeText(this,"ブラウザを開けません",Toast.LENGTH_SHORT).show();}
        });
        card.addView(source);addGap(card,3);
        card.addView(text("個人の非公式の実験アプリです。ヤマハ発動機および各社の公式アプリとは関係ありません。",12,MUTED));
        addCard(body,card);
        setContentView(root);root.requestApplyInsets();render();
    }
    private String versionName(){
        try{
            String version=getPackageManager().getPackageInfo(getPackageName(),0).versionName;
            return version==null?"":version;
        }catch(PackageManager.NameNotFoundException e){return "";}
    }
    private boolean hasBluetoothPermissions(){
        return checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)==PackageManager.PERMISSION_GRANTED&&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED;
    }
    private void cancelAutoLaunch(){autoLaunchPending=false;autoMeterAfterStart=false;}
    private void openMeter(){startActivity(new Intent(this,MeterActivity.class));}
    private void maybeAutoStart(){
        if(!resumed||service==null||isFinishing()||isDestroyed())return;
        if(autoMeterAfterStart){
            if(service.isStopping()){autoMeterAfterStart=false;return;}
            if(service.isActive()){autoMeterAfterStart=false;openMeter();return;}
            if(!startPending)autoMeterAfterStart=false;
            return;
        }
        if(!autoLaunchPending)return;
        autoLaunchPending=false;
        // Reuse the running service rather than toggling/restarting it.
        AutoStartPolicy.Action action=AutoStartPolicy.decide(
                hasBluetoothPermissions(),service.hasRemembered(),service.isActive(),service.isStopping());
        if(action==AutoStartPolicy.Action.SHOW_METER)openMeter();
        else if(action==AutoStartPolicy.Action.START_AND_SHOW_METER)autoMeterAfterStart=startMonitor();
    }
    private void toggle(){
        cancelAutoLaunch();
        if(service==null||startPending)return;
        if(service.isActive()){service.stopMonitoring();render();return;}
        if(!hasBluetoothPermissions()){
            ArrayList<String> p=new ArrayList<>(Arrays.asList(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT));
            if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)p.add(Manifest.permission.POST_NOTIFICATIONS);
            requestPermissions(p.toArray(new String[0]),REQ_BT);return;
        }
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED&&!getPreferences(MODE_PRIVATE).getBoolean("notificationAsked",false)){
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},REQ_BT);return;
        }
        startMonitor();
    }
    @Override public void onRequestPermissionsResult(int code,String[] p,int[] results){
        super.onRequestPermissionsResult(code,p,results);
        if(code!=REQ_BT)return;
        getPreferences(MODE_PRIVATE).edit().putBoolean("notificationAsked",true).apply();
        if(hasBluetoothPermissions()&&visible&&service!=null&&!service.isActive())startMonitor();
        else if(!hasBluetoothPermissions())Toast.makeText(this,"Bluetooth権限が必要です",Toast.LENGTH_LONG).show();
    }
    private boolean startMonitor(){
        startPending=true;render();boolean started=false;
        try{startForegroundService(new Intent(this,MonitorService.class).setAction(MonitorService.START));started=true;}
        catch(Exception e){Toast.makeText(this,"常駐開始失敗: "+e.getClass().getSimpleName(),Toast.LENGTH_LONG).show();}
        // Enter the meter only once the service accepts START; otherwise stay on Main.
        handler.postDelayed(()->{startPending=false;render();maybeAutoStart();},1200);
        return started;
    }
    private void colorButton(Button b,boolean selected){
        UiButtons.textColor(b,selected?0xff112720:FG);UiButtons.color(b,selected?MINT:0xff324652);
    }
    private void render(){
        if(start==null)return;
        MonitorService s=service;boolean active=s!=null&&s.isActive();
        start.setText(active?(s.isStopping()?"STOP中…":"STOP"):"START");start.setEnabled(s!=null&&!startPending&&!s.isStopping());
        UiButtons.textColor(start,active?FG:0xff112720);
        UiButtons.color(start,active?0xff8a3947:MINT);
        if(s==null){
            status.setText("サービス準備中");detail.setText("");share.setEnabled(false);forget.setEnabled(false);
            for(Button b:intervalButtons)b.setEnabled(false);return;
        }
        status.setText(s.status());status.setTextColor(s.fresh(0)?MINT:active?WARN:MUTED);
        detail.setText(s.detail());detail.setVisibility(s.detail().isEmpty()?View.GONE:View.VISIBLE);
        selected.setText(s.selectedInfo());signal.setText(s.signal());
        forget.setEnabled(!active&&s.hasRemembered());share.setEnabled(!s.isExporting());
        for(int i=0;i<intervalButtons.length;i++){Button b=intervalButtons[i];b.setEnabled(!s.isStopping());colorButton(b,s.interval()==intervals[i]);}
        stats.setText(s.telemetryStatus());last.setText(s.lastAge()+(s.fresh(0)?"":" / 未更新・最終値"));
        for(int i=0;i<values.length;i++){
            String v=s.value(i);if(!v.contentEquals(values[i].getText()))values[i].setText(v);
            int color=s.fresh(i)&&!v.equals("—")?FG:STALE;values[i].setTextColor(color);units[i].setTextColor(color==FG?MUTED:STALE);
        }
        // Candidate rows are rebuilt only when eligibility/details change; preserve touch targets.
        boolean displayCandidates=s.isChoosing()||(!s.hasRemembered()&&active);
        List<MonitorService.Device> found=displayCandidates?s.candidates():Collections.emptyList();
        StringBuilder key=new StringBuilder().append(s.isChoosing());
        for(MonitorService.Device d:found)key.append('|').append(d.address).append(':').append(d.rssi).append(':').append(d.bonded).append(':').append(d.connectable);
        if(!key.toString().equals(candidateKey)){
            candidateKey=key.toString();candidates.removeAllViews();
            for(MonitorService.Device d:found){
                LinearLayout item=vertical();item.setPadding(dp(8),dp(7),dp(8),dp(7));item.setBackground(background(0xff20343e,BORDER,8));
                item.addView(text(d.title()+"  "+d.type(),14,FG));item.addView(text(d.address+" / "+d.rssi+" dBm",12,MUTED));
                item.addView(text((d.bonded?"ペアリング済み":"未ペアリング")+" / "+(d.connectable?"接続可能広告":"通常広告"),12,MUTED));
                if(s.isChoosing()){String address=d.address;item.setClickable(true);item.setOnClickListener(v->{if(service!=null)service.choose(address);render();});}
                LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(5);candidates.addView(item,p);
            }
        }
        console.setVisibility(showConsole?View.VISIBLE:View.GONE);logToggle.setText(showConsole?"接続ログを閉じる":"接続ログを表示");
        if(showConsole){String log=s.recentLog();if(!log.equals(lastConsole)){lastConsole=log;console.setText(log);}}
    }
    private void export(){
        MonitorService s=service;if(s==null||s.isExporting())return;
        s.export(f->{if(isFinishing()||isDestroyed())return;shareFile(f);render();},e->{if(!isFinishing()&&!isDestroyed()){Toast.makeText(this,"ZIP作成失敗",Toast.LENGTH_LONG).show();render();}});
        render();
    }
    private void shareFile(File f){
        Uri uri=Uri.parse("content://jp.waiasu.vehicleprobe.diagnostics/"+f.getName());
        Intent intent=new Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM,uri).putExtra(Intent.EXTRA_SUBJECT,f.getName());
        intent.setClipData(ClipData.newRawUri("diagnostic ZIP",uri));intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{startActivity(Intent.createChooser(intent,"診断ZIPを共有"));}catch(Exception e){Toast.makeText(this,"共有できません: "+e.getClass().getSimpleName(),Toast.LENGTH_LONG).show();}
    }
}
