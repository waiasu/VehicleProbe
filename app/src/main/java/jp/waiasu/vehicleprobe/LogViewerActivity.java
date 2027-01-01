package jp.waiasu.vehicleprobe;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.pm.ActivityInfo;
import android.os.*;
import android.text.InputType;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.io.InterruptedIOException;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

/** Settings, then graph. Acquisition belongs exclusively to the foreground service. */
public final class LogViewerActivity extends Activity {
    private static final int BG=0xff101820,FG=0xffe8f1f4,MUTED=0xffa5b8c3,MINT=0xff7ce4c6;
    private final LoggerSettings config=new LoggerSettings();
    private final EditText[] lows=new EditText[MonitorValues.LABELS.length],highs=new EditText[MonitorValues.LABELS.length];
    private final CheckBox[] checks=new CheckBox[MonitorValues.LABELS.length];
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor reader=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,new LinkedBlockingQueue<>(),r->{Thread t=new Thread(r,"vehicle-graph");t.setDaemon(true);return t;});
    private final LogGraphReader graphReader=new LogGraphReader();
    private final SimpleDateFormat date=new SimpleDateFormat("M/d HH:mm:ss",Locale.JAPAN),sampleDate=new SimpleDateFormat("M/d HH:mm:ss.SSS",Locale.JAPAN);
    private TelemetryRecorder recorder;
    private SharedPreferences prefs;
    private TelemetryStore.Snapshot snapshot;
    private LogGraphView graph;
    private TextView info,range,readTime;
    private Future<?> plotJob,cursorJob,openJob;
    private boolean showingGraph,clearing,destroyed;
    private long retainedStart,retainedEnd; // Only for this LOG VIEWER Activity instance.
    private int graphGeneration,cursorGeneration,screenGeneration;
    private int normalCutoutMode;
    private final Runnable refresh=this::loadPlot;
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        normalCutoutMode=getWindow().getAttributes().layoutInDisplayCutoutMode;
        recorder=TelemetryRecorder.get(this);prefs=getSharedPreferences("logger-display-v1",MODE_PRIVATE);
        for(int i=0;i<config.selected.length;i++){
            config.selected[i]=prefs.getBoolean("show"+i,config.selected[i]);
            try{
                double a=Double.parseDouble(prefs.getString("low"+i,number(config.low[i]))),z=Double.parseDouble(prefs.getString("high"+i,number(config.high[i])));
                if(LoggerSettings.valid(a,z)){config.low[i]=a;config.high[i]=z;}
            }catch(Exception ignored){}
        }
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::goBack);
        settings();
    }
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private static String number(double d){return d==Math.rint(d)&&Math.abs(d)<1e15?Long.toString((long)d):Double.toString(d);}
    private LinearLayout vertical(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private TextView text(String s,float size,int color){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);return t;}
    private Button button(String s,Runnable action){
        Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setTextSize(14);b.setMinHeight(dp(44));b.setTextColor(FG);
        b.setBackgroundTintList(ColorStateList.valueOf(0xff324652));b.setOnClickListener(v->action.run());return b;
    }
    private void root(LinearLayout layout){
        // The graph reserves only real cutouts, even while transient bars are revealed.
        // Settings retain the previous system-bar and cutout padding.
        final boolean fullScreen=showingGraph;
        layout.setBackgroundColor(BG);layout.setFocusableInTouchMode(true);layout.setOnApplyWindowInsetsListener((v,i)->{
            int types=WindowInsets.Type.displayCutout();
            if(!fullScreen)types|=WindowInsets.Type.systemBars();
            android.graphics.Insets in=i.getInsets(types);
            v.setPadding(in.left,in.top,in.right,in.bottom);return i;
        });
        setContentView(layout);
        configureWindow(fullScreen);
        layout.requestFocus();layout.requestApplyInsets();
    }
    private void configureWindow(boolean fullScreen){
        Window w=getWindow();
        w.setDecorFitsSystemWindows(!fullScreen);
        WindowManager.LayoutParams p=w.getAttributes();
        int cutoutMode=fullScreen?WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS:normalCutoutMode;
        if(p.layoutInDisplayCutoutMode!=cutoutMode){p.layoutInDisplayCutoutMode=cutoutMode;w.setAttributes(p);}
        WindowInsetsController c=w.getInsetsController();
        if(c==null)return;
        if(fullScreen){
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            c.hide(WindowInsets.Type.systemBars());
        }else{
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_DEFAULT);
            c.show(WindowInsets.Type.systemBars());
        }
    }
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(focus&&showingGraph)configureWindow(true);
    }
    @Override public void onConfigurationChanged(Configuration config){
        super.onConfigurationChanged(config);
        if(showingGraph)configureWindow(true);
        getWindow().getDecorView().requestApplyInsets();
    }
    private void divider(LinearLayout parent){View v=new View(this);v.setBackgroundColor(0xff344955);parent.addView(v,new LinearLayout.LayoutParams(-1,dp(1)));}
    private void persist(){
        SharedPreferences.Editor e=prefs.edit();
        for(int i=0;i<config.selected.length;i++){e.putBoolean("show"+i,config.selected[i]);e.putString("low"+i,number(config.low[i]));e.putString("high"+i,number(config.high[i]));}
        e.apply();
    }
    private boolean takeSettings(boolean strict){
        boolean ok=true;
        for(int i=0;i<config.selected.length;i++){
            if(checks[i]==null)continue;
            config.selected[i]=checks[i].isChecked();
            try{
                double a=Double.parseDouble(lows[i].getText().toString().trim()),b=Double.parseDouble(highs[i].getText().toString().trim());
                if(!LoggerSettings.valid(a,b))throw new IllegalArgumentException();
                config.low[i]=a;config.high[i]=b;
            }catch(Exception e){if(strict){highs[i].setError("上限は下限より大きい数値");if(ok)highs[i].requestFocus();}ok=false;}
        }
        persist();return ok;
    }
    private EditText rangeInput(double value,String label){
        EditText e=new EditText(this);e.setText(number(value));e.setTextSize(14);e.setTextColor(FG);e.setSingleLine(true);
        e.setSelectAllOnFocus(true);e.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL|InputType.TYPE_NUMBER_FLAG_SIGNED);
        e.setContentDescription(label);return e;
    }
    private void settings(){
        if(showingGraph&&graph!=null&&graph.hasData()){retainedStart=graph.rangeStart();retainedEnd=graph.rangeEnd();}
        cancelGraph();showingGraph=false;int generation=++screenGeneration;graph=null;
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        LinearLayout layout=vertical();LinearLayout header=vertical();header.setPadding(dp(12),dp(5),dp(12),dp(4));
        LinearLayout title=row();
        info=text("保存量を確認中…",12,MUTED);title.addView(info,new LinearLayout.LayoutParams(0,-2,1));
        Button display=button("表示する",()->{
            if(!takeSettings(true))return;
            boolean selected=false;for(boolean b:config.selected)selected|=b;
            if(!selected){Toast.makeText(this,"表示項目を選択してください",Toast.LENGTH_SHORT).show();return;}
            ((android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(getWindow().getDecorView().getWindowToken(),0);
            showGraph();
        });display.setTextColor(0xff112720);display.setBackgroundTintList(ColorStateList.valueOf(MINT));title.addView(display);
        header.addView(title);
        LinearLayout labels=row();labels.setPadding(dp(4),dp(1),dp(4),0);
        labels.addView(text("表示項目",12,MUTED),new LinearLayout.LayoutParams(0,-2,1.65f));
        labels.addView(text("下限 0%",12,MUTED),new LinearLayout.LayoutParams(0,-2,1));
        labels.addView(text("上限 100%",12,MUTED),new LinearLayout.LayoutParams(0,-2,1));header.addView(labels);layout.addView(header);
        ScrollView scroll=new ScrollView(this);LinearLayout list=vertical();list.setPadding(dp(12),0,dp(12),dp(16));scroll.addView(list);
        for(int i=0;i<config.selected.length;i++){
            int index=i;
            LinearLayout field=row();field.setMinimumHeight(dp(55));
            CheckBox check=new CheckBox(this);checks[i]=check;check.setText(MonitorValues.LABELS[i]+(MonitorValues.UNITS[i].isEmpty()?"":" ("+MonitorValues.UNITS[i]+")"));
            check.setTextSize(13);check.setTextColor(LoggerSettings.COLORS[i]);check.setChecked(config.selected[i]);check.setButtonTintList(ColorStateList.valueOf(LoggerSettings.COLORS[i]));
            check.setOnCheckedChangeListener((b,v)->{config.selected[index]=v;prefs.edit().putBoolean("show"+index,v).apply();});
            field.addView(check,new LinearLayout.LayoutParams(0,-2,1.65f));
            lows[i]=rangeInput(config.low[i],MonitorValues.LABELS[i]+" 下限");highs[i]=rangeInput(config.high[i],MonitorValues.LABELS[i]+" 上限");
            field.addView(lows[i],new LinearLayout.LayoutParams(0,-2,1));field.addView(highs[i],new LinearLayout.LayoutParams(0,-2,1));
            list.addView(field);divider(list);
        }
        LinearLayout actions=row();actions.setPadding(0,dp(8),0,0);
        actions.addView(button("設定値オールリセット",this::reset),new LinearLayout.LayoutParams(0,-2,1.25f));
        actions.addView(button("ログデータ削除",this::confirmClear),new LinearLayout.LayoutParams(0,-2,1));list.addView(actions);
        layout.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));root(layout);
        updateInfo(generation);
    }
    private void updateInfo(int gen){
        reader.execute(()->{
            try{
                TelemetryStore.Snapshot s=recorder.snapshot();
                String line=String.format(Locale.JAPAN,"保存 %.2f / 128 MiB  ・  %,d 件",s.bytes/1048576.0,s.count);
                if(s.count>0)line+="\n"+new SimpleDateFormat("M/d HH:mm",Locale.JAPAN).format(new Date(s.first))+" ～ "+new SimpleDateFormat("M/d HH:mm",Locale.JAPAN).format(new Date(s.last));
                final String result=line;
                main.post(()->{if(!destroyed&&screenGeneration==gen&&!showingGraph)info.setText(result);});
            }catch(Exception e){main.post(()->{if(!destroyed&&screenGeneration==gen&&!showingGraph)info.setText("ログ確認失敗: "+e.getMessage());});}
        });
    }
    private void reset(){
        for(int i=0;i<config.selected.length;i++){config.low[i]=LoggerSettings.DEFAULT_LOW[i];config.high[i]=LoggerSettings.DEFAULT_HIGH[i];lows[i].setText(number(config.low[i]));highs[i].setText(number(config.high[i]));highs[i].setError(null);}
        persist();Toast.makeText(this,"上下限を初期値に戻しました",Toast.LENGTH_SHORT).show();
    }
    private void confirmClear(){
        if(clearing)return;
        new AlertDialog.Builder(this).setTitle("車両ログを全削除しますか？")
            .setMessage("診断ログと表示設定は残ります。取得中の場合は新しいデータの記録を続けます。")
            .setNegativeButton("キャンセル",null).setPositiveButton("削除",(d,w)->{
                clearing=true;info.setText("削除中…");
                recorder.clear(error->main.post(()->{
                    if(destroyed)return;clearing=false;
                    if(error==null)retainedStart=retainedEnd=0;
                    Toast.makeText(this,error==null?"車両ログを削除しました":"削除失敗: "+error.getMessage(),Toast.LENGTH_SHORT).show();
                    if(!showingGraph)updateInfo(screenGeneration);
                }));
            }).show();
    }
    private void showGraph(){
        if(clearing){Toast.makeText(this,"削除中です",Toast.LENGTH_SHORT).show();return;}
        cancelGraph();showingGraph=true;int gen=++screenGeneration;snapshot=null;
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        LinearLayout layout=vertical();LinearLayout header=row();header.setPadding(dp(12),dp(4),dp(12),dp(5));
        range=text("読み込み中…",13,MUTED);range.setSingleLine(true);range.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(range,new LinearLayout.LayoutParams(0,-2,1));
        readTime=text("",13,MUTED);readTime.setSingleLine(true);readTime.setGravity(Gravity.END);header.addView(readTime);
        layout.addView(header);
        graph=new LogGraphView(this,config,new LogGraphView.Listener(){
            @Override public void rangeChanged(){schedulePlot();}
            @Override public void cursorChanged(long t){selectTime(t);}
        });
        layout.addView(graph,new LinearLayout.LayoutParams(-1,0,1));root(layout);
        openJob=reader.submit(()->{
            try{
                TelemetryStore.Snapshot s=recorder.snapshot();
                main.post(()->{if(!destroyed&&showingGraph&&screenGeneration==gen){snapshot=s;graph.open(s,retainedStart,retainedEnd);if(s.count==0){retainedStart=retainedEnd=0;range.setText("記録なし");}}});
            }catch(Exception e){main.post(()->{if(!destroyed&&showingGraph&&screenGeneration==gen){range.setText("読み込み失敗");graph.failed("ログを読み込めません");}});}
        });
    }
    private void schedulePlot(){
        if(!showingGraph||graph==null||!graph.hasData()||snapshot==null)return;
        ++graphGeneration;if(plotJob!=null)plotJob.cancel(true);
        reader.purge();main.removeCallbacks(refresh);
        range.setText(date.format(new Date(graph.rangeStart()))+" ～ "+date.format(new Date(graph.rangeEnd())));
        main.postDelayed(refresh,55);
    }
    private void loadPlot(){
        if(!showingGraph||graph==null||snapshot==null)return;
        final int gen=graphGeneration,screen=screenGeneration;
        final long a=graph.rangeStart(),b=graph.rangeEnd();final int width=graph.columns();
        final TelemetryStore.Snapshot s=snapshot;final boolean[] chosen=config.selected.clone();
        plotJob=reader.submit(()->{
            try{
                LogGraphReader.Plot plot=graphReader.read(s,a,b,width,chosen,()->Thread.currentThread().isInterrupted());
                main.post(()->{if(!destroyed&&showingGraph&&screenGeneration==screen&&graphGeneration==gen)graph.showPlot(plot);});
            }catch(InterruptedIOException ignored){}
            catch(Exception e){main.post(()->{if(!destroyed&&showingGraph&&screenGeneration==screen&&graphGeneration==gen)graph.failed("読み込み失敗");});}
        });
    }
    private void selectTime(long t){
        ++cursorGeneration;if(cursorJob!=null)cursorJob.cancel(true);reader.purge();
        graph.showReadings(null);
        if(t==Long.MIN_VALUE||snapshot==null){readTime.setText("");return;}
        final int gen=cursorGeneration,screen=screenGeneration;final TelemetryStore.Snapshot s=snapshot;
        readTime.setText(sampleDate.format(new Date(t))+" / 読み込み中");
        cursorJob=reader.submit(()->{
            TelemetryStore.Sample sample=null;
            try{sample=graphReader.nearest(s,t);}catch(Exception ignored){}
            final TelemetryStore.Sample found=sample;
            main.post(()->{
                if(destroyed||!showingGraph||screenGeneration!=screen||cursorGeneration!=gen)return;
                if(found==null){readTime.setText(sampleDate.format(new Date(t))+" / 記録なし");return;}
                graph.cursor(found.time);readTime.setText(sampleDate.format(new Date(found.time)));
                graph.showReadings(found);
            });
        });
    }
    private void cancelGraph(){
        ++graphGeneration;++cursorGeneration;main.removeCallbacks(refresh);
        if(plotJob!=null)plotJob.cancel(true);if(cursorJob!=null)cursorJob.cancel(true);if(openJob!=null)openJob.cancel(true);reader.purge();
    }
    private void goBack(){if(showingGraph)settings();else {retainedStart=retainedEnd=0;takeSettings(false);finish();}}
    @SuppressWarnings("deprecation")
    @Override public void onBackPressed(){goBack();}
    @Override protected void onPause(){if(!showingGraph)takeSettings(false);super.onPause();}
    @Override protected void onDestroy(){destroyed=true;cancelGraph();main.removeCallbacksAndMessages(null);reader.shutdownNow();super.onDestroy();}
}
