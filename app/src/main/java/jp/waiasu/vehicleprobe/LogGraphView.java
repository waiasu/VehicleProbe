package jp.waiasu.vehicleprobe;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** Interactive time viewport. No disk I/O or full-log processing on the UI thread. */
final class LogGraphView extends View {
    interface Listener {void rangeChanged();void cursorChanged(long time);}
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF chart=new RectF();
    private final LoggerSettings settings;
    private final String[] readings=new String[MonitorValues.LABELS.length];
    private final Listener listener;
    private final ScaleGestureDetector scale;
    private final float density;
    private static final long DEFAULT_SPAN=LogViewport.DEFAULT_SPAN,MIN_SPAN=1000;
    private long floor,latest,start,end,cursor=Long.MIN_VALUE;
    private boolean available,drag,scaled;
    private float xDown,yDown,lastX;
    private LogGraphReader.Plot plot;
    private String notice="ログ読み込み中…";
    private final SimpleDateFormat clock=new SimpleDateFormat("HH:mm:ss",Locale.JAPAN);
    private final SimpleDateFormat minute=new SimpleDateFormat("HH:mm",Locale.JAPAN);
    private final SimpleDateFormat day=new SimpleDateFormat("M/d HH:mm",Locale.JAPAN);
    private final SimpleDateFormat precise=new SimpleDateFormat("HH:mm:ss.SSS",Locale.JAPAN);
    LogGraphView(Context context,LoggerSettings settings,Listener listener){
        super(context);this.settings=settings;this.listener=listener;density=getResources().getDisplayMetrics().density;
        setBackgroundColor(0xff14212a);setContentDescription("記録グラフ。左右スワイプで移動、ピンチで時間軸を拡大縮小、タップで実測値。");
        setClickable(true);setFocusable(true);
        showReadings(null);
        scale=new ScaleGestureDetector(context,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
            @Override public boolean onScaleBegin(ScaleGestureDetector d){scaled=true;drag=true;return available;}
            @Override public boolean onScale(ScaleGestureDetector d){
                double factor=d.getScaleFactor();
                if(!Double.isFinite(factor)||factor<=0||chart.width()<=0)return false;
                double f=Math.max(0,Math.min(1,(d.getFocusX()-chart.left)/chart.width()));
                long span=end-start;long next=Math.max(MIN_SPAN,Math.min(maxSpan(),Math.round(span/factor)));
                long anchor=start+Math.round(span*f);setRange(anchor-Math.round(next*f),next);return true;
            }
        });scale.setQuickScaleEnabled(false);
    }
    private float dp(float n){return n*density;}
    void open(TelemetryStore.Snapshot s,long previousStart,long previousEnd){
        available=s.count>0;cursor=Long.MIN_VALUE;plot=null;showReadings(null);
        if(available){
            LogViewport v=LogViewport.open(s.first,s.last,previousStart,previousEnd);
            floor=v.floor;latest=s.last;start=v.start;end=v.end;notice="";listener.rangeChanged();
        }else notice="まだ車両ログがありません";
        invalidate();
    }
    void failed(String message){notice=message;invalidate();}
    void showPlot(LogGraphReader.Plot data){plot=data;notice="";invalidate();}
    void cursor(long t){cursor=t;invalidate();}
    void showReadings(TelemetryStore.Sample sample){
        for(int i=0;i<readings.length;i++){
            String value=sample==null||!settings.selected[i]?"—":MonitorValues.value(i,sample.id1,sample.id72);
            readings[i]=MonitorValues.UNITS[i].isEmpty()?value:value+" "+MonitorValues.UNITS[i];
        }
        invalidate();
    }
    long rangeStart(){return start;}long rangeEnd(){return end;}
    int columns(){return Math.max(1,(int)chart.width());}
    boolean hasData(){return available;}
    private long minStart(){return floor;}
    private long maxSpan(){return Math.max(DEFAULT_SPAN,latest-minStart());}
    private void setRange(long a,long span){
        long min=minStart(),max=latest-span;
        if(max<min)max=min;
        long next=Math.max(min,Math.min(max,a));
        if(next==start&&next+span==end)return;
        start=next;end=next+span;cursor=Long.MIN_VALUE;
        listener.cursorChanged(Long.MIN_VALUE);listener.rangeChanged();invalidate();
    }
    @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
        chart.set(dp(42),dp(8),Math.max(dp(43),w-dp(12)),Math.max(dp(9),h-dp(27)));
        if(available)listener.rangeChanged();
    }
    private float x(long t){return chart.left+(float)((double)(t-start)/Math.max(1,end-start)*chart.width());}
    private float y(int n,double val){return chart.bottom-(float)(LoggerSettings.normalize(val,settings.low[n],settings.high[n])*chart.height());}
    private void line(Canvas c,float x1,float y1,float x2,float y2,int color,float width){
        p.setColor(color);p.setStrokeWidth(width);p.setStyle(Paint.Style.STROKE);c.drawLine(x1,y1,x2,y2,p);p.setStyle(Paint.Style.FILL);
    }
    private void text(Canvas c,String s,float x,float y,int color,float size,Paint.Align align){
        p.setColor(color);p.setTextSize(dp(size));p.setTextAlign(align);p.setStyle(Paint.Style.FILL);c.drawText(s,x,y,p);
    }
    private String tick(long t){
        long span=end-start;Date date=new Date(t);
        return span>=86400000?day.format(date):span>=120000?minute.format(date):span>=10000?clock.format(date):precise.format(date);
    }
    /** Abbreviations are for the on-chart legend only; leave monitor/settings labels intact. */
    private static String legendLabel(int i){
        switch(i){
            case 7:return "スロットル開度";
            case 14:return "システム状態";
            case 16:return "短期燃料補正";
            case 17:return "長期燃料補正";
            default:return MonitorValues.LABELS[i];
        }
    }
    /** On-chart legend: one compact row per selected series; never consumes touch events. */
    private void drawLegend(Canvas c){
        int count=0;for(boolean selected:settings.selected)if(selected)count++;
        float margin=dp(4),pad=dp(3),gap=dp(3);
        float height=chart.height()-margin*2-pad*2,width=chart.width()-margin*2-pad*2;
        if(count==0||height<=0||width<=gap)return;
        float rowHeight=Math.min(dp(15),height/count);
        float fontSize=Math.min(dp(11),rowHeight/1.26f);
        p.setStyle(Paint.Style.FILL);p.setTextSize(fontSize);
        // The smallest common right edge that leaves a gap on every selected row.
        float pairWidth=0;
        for(int i=0;i<readings.length;i++)if(settings.selected[i]){
            pairWidth=Math.max(pairWidth,p.measureText(legendLabel(i))+p.measureText(readings[i]));
        }
        float textWidth=pairWidth+gap;
        if(textWidth>width){
            fontSize*=(width-gap)/pairWidth;textWidth=width;
        }
        float left=chart.left+margin,top=chart.top+margin,right=left+pad*2+textWidth,bottom=top+pad*2+rowHeight*count;
        c.save();c.clipRect(chart);
        p.setColor(0xb3101820);c.drawRoundRect(left,top,right,bottom,dp(3),dp(3),p);
        p.setTextSize(fontSize);Paint.FontMetrics m=p.getFontMetrics();
        float baseline=top+pad+(rowHeight-(m.descent-m.ascent))*0.5f-m.ascent;
        for(int i=0;i<readings.length;i++)if(settings.selected[i]){
            p.setColor(LoggerSettings.COLORS[i]);p.setTextAlign(Paint.Align.LEFT);
            c.drawText(legendLabel(i),left+pad,baseline,p);
            p.setTextAlign(Paint.Align.RIGHT);c.drawText(readings[i],right-pad,baseline,p);
            baseline+=rowHeight;
        }
        c.restore();
    }
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);
        int muted=0xffa5b8c3,grid=0xff344955;
        for(int i=0;i<=4;i++){
            float y=chart.bottom-chart.height()*i/4;
            line(c,chart.left,y,chart.right,y,grid,dp(1));
            text(c,i*25+"%",chart.left-dp(5),y+dp(4),muted,10,Paint.Align.RIGHT);
        }
        if(!available){
            drawLegend(c);text(c,notice,(chart.left+chart.right)/2,(chart.top+chart.bottom)/2,muted,13,Paint.Align.CENTER);return;
        }
        int ticks=end-start<10000?2:chart.width()<dp(320)?3:4;
        for(int i=0;i<=ticks;i++){
            long t=start+(end-start)*i/ticks;float x=chart.left+chart.width()*i/ticks;
            line(c,x,chart.top,x,chart.bottom,grid,dp(1));
            text(c,tick(t),x,chart.bottom+dp(20),muted,10,i==0?Paint.Align.LEFT:i==ticks?Paint.Align.RIGHT:Paint.Align.CENTER);
        }
        // Reproject the previous result while a replacement viewport is computing.
        c.save();c.clipRect(chart);
        if(plot!=null){
            for(int n=0;n<settings.selected.length;n++){
                if(!settings.selected[n])continue;
                int color=LoggerSettings.COLORS[n];
                LogGraphReader.Envelope previous=null;
                for(LogGraphReader.Envelope b:plot.bins){
                    if(b==null)continue;
                    if(Double.isNaN(b.first[n])){previous=null;continue;}
                    float x1=x(b.firstTime[n]),x2=x(b.lastTime[n]),xm=(x1+x2)*0.5f;
                    float firstY=y(n,b.first[n]),lastY=y(n,b.last[n]);
                    if(previous!=null&&!b.broken[n]&&!previous.missing[n]){
                        float px=x(previous.lastTime[n]),py=y(n,previous.last[n]);
                        if(n==14){line(c,px,py,x1,py,color,dp(1.45f));line(c,x1,py,x1,firstY,color,dp(1.45f));}
                        else line(c,px,py,x1,firstY,color,dp(1.45f));
                    }
                    // A single pixel-column keeps both extremes, not just the average.
                    line(c,xm,y(n,b.low[n]),xm,y(n,b.high[n]),color,dp(1.45f));
                    if(!b.broken[n])line(c,x1,firstY,x2,lastY,color,dp(1.45f));
                    p.setColor(color);c.drawCircle(x1,firstY,dp(1.2f),p);
                    previous=b.missing[n]?null:b;
                }
            }
        }
        if(cursor!=Long.MIN_VALUE&&cursor>=start&&cursor<=end)line(c,x(cursor),chart.top,x(cursor),chart.bottom,0xfff2f2f2,dp(1));
        c.restore();
        drawLegend(c);
        if(!notice.isEmpty())text(c,notice,(chart.left+chart.right)/2,(chart.top+chart.bottom)/2,muted,13,Paint.Align.CENTER);
        else if(plot==null)text(c,"読み込み中…",(chart.left+chart.right)/2,(chart.top+chart.bottom)/2,muted,13,Paint.Align.CENTER);
        else if(plot.samples==0&&plot.start==start&&plot.end==end)text(c,"この範囲に記録なし",(chart.left+chart.right)/2,(chart.top+chart.bottom)/2,muted,13,Paint.Align.CENTER);
    }
    @Override public boolean performClick(){super.performClick();return true;}
    @Override public boolean onTouchEvent(android.view.MotionEvent e){
        if(!available)return true;
        scale.onTouchEvent(e);
        switch(e.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                xDown=lastX=e.getX();yDown=e.getY();drag=false;scaled=false;return true;
            case MotionEvent.ACTION_POINTER_DOWN:drag=true;scaled=true;return true;
            case MotionEvent.ACTION_POINTER_UP:
                int remain=e.getActionIndex()==0?1:0;
                if(remain<e.getPointerCount())lastX=e.getX(remain);
                return true;
            case MotionEvent.ACTION_MOVE:
                if(!scale.isInProgress()&&e.getPointerCount()==1){
                    float x=e.getX();if(Math.abs(x-xDown)>dp(5)||Math.abs(e.getY()-yDown)>dp(5))drag=true;
                    if(drag&&chart.width()>0){long delta=Math.round((double)(lastX-x)*(end-start)/chart.width());setRange(start+delta,end-start);}
                    lastX=x;
                }return true;
            case MotionEvent.ACTION_UP:
                if(!drag&&!scaled&&chart.width()>0){
                    performClick();
                    float f=Math.max(0,Math.min(1,(e.getX()-chart.left)/chart.width()));
                    cursor=start+Math.round((double)f*(end-start));listener.cursorChanged(cursor);invalidate();
                }
                return true;
            default:return true;
        }
    }
}
