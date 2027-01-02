package jp.waiasu.vehicleprobe;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;
import android.view.MotionEvent;

/** Fixed 430x188 XMAX usable-area reference layout, centered and scaled from the actual view bounds. */
final class MeterView extends View {
    static final float WIDTH=430,HEIGHT=188;
    // Physical CCU overlays intrude slightly into the otherwise usable area.
    private static final float TACH_TOP_SHIFT=5,RIGHT_INSET=5;
    private static final int BG=0xff000000,FG=0xfff1f5f9,MUTED=0xffadb9c3,
        TRACK=0xff34404a,TPS_TRACK=0xff29463f,TPS=0xff63e4c5,STALE=0xff65717b,
        ALERT=0xffffbe80,DIVIDER=0xff38434c,
        RED_TRACK=0xff5a2024,RED_ACTIVE=0xffff525b,RED_LABEL=0xffff7379;
    private static final Typeface REGULAR=Typeface.create("sans-serif",Typeface.NORMAL);
    private static final Typeface BOLD=Typeface.create("sans-serif",Typeface.BOLD);
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tach=new Path(),tps=new Path(),segment=new Path();
    private final PathMeasure tachMeasure,tpsMeasure;
    private final float[] position=new float[2],tangent=new float[2];
    private MeterValues readings=MeterValues.EMPTY;
    private AccelerationRuns.Snapshot acceleration=AccelerationRuns.Snapshot.EMPTY;
    private final Runnable armAcceleration;
    private static final int PAGES=4,ACCEL_PAGE=3,NEXT=1,START=2;
    private static final float RIGHT_X=295-RIGHT_INSET,RIGHT_VALUE_WIDTH=89;
    private final RectF nextButton=new RectF(386,162,413,181),startButton=new RectF(377,89,413,106);
    private boolean canStart;
    private int page,pressed;

    MeterView(Context context,Runnable armAcceleration){
        super(context);
        this.armAcceleration=armAcceleration;
        setBackgroundColor(BG);
        setContentDescription("メーターモード：回転数、スロットル、水温、電圧、総走行距離、詳細データ、加速計測");
        // A rising left section becomes a straight high-RPM strip, unlike a circular dial.
        tach.moveTo(12,54);
        tach.lineTo(62,25);
        tach.quadTo(76,19,99,19);
        tach.lineTo(418-RIGHT_INSET,19);
        tps.set(tach);tps.offset(0,13);
        tachMeasure=new PathMeasure(tach,false);
        tpsMeasure=new PathMeasure(tps,false);
    }
    void update(MeterValues next,AccelerationRuns.Snapshot data,boolean canStart){
        boolean changed=!readings.same(next)||(page==ACCEL_PAGE&&(!acceleration.same(data)||this.canStart!=canStart));
        readings=next;acceleration=data;this.canStart=canStart;
        if(changed)invalidate();
    }
    int page(){return page;}
    void setPage(int page){this.page=Math.max(0,Math.min(PAGES-1,page));pressed=0;invalidate();}
    private int hit(float x,float y){
        float w=getWidth()-getPaddingLeft()-getPaddingRight(),h=getHeight()-getPaddingTop()-getPaddingBottom();
        if(w<=0||h<=0)return 0;
        float scale=Math.min(w/WIDTH,h/HEIGHT);
        x=(x-getPaddingLeft()-(w-WIDTH*scale)/2)/scale;
        y=(y-getPaddingTop()-(h-HEIGHT*scale)/2)/scale;
        if(x>=379&&x<=420&&y>=155&&y<=188)return NEXT;
        if(page==ACCEL_PAGE&&canStart&&x>=372&&x<=420&&y>=84&&y<=111)return START;
        return 0;
    }
    @Override public boolean onTouchEvent(MotionEvent event){
        switch(event.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                pressed=hit(event.getX(),event.getY());if(pressed==0)return false;invalidate();return true;
            case MotionEvent.ACTION_MOVE:return pressed!=0;
            case MotionEvent.ACTION_UP:
                int action=pressed;pressed=0;invalidate();
                if(action!=0&&action==hit(event.getX(),event.getY())){
                    performClick();
                    if(action==NEXT)setPage((page+1)%PAGES);
                    else if(action==START)armAcceleration.run();
                }
                return action!=0;
            case MotionEvent.ACTION_CANCEL:pressed=0;invalidate();return true;
            default:return pressed!=0;
        }
    }
    @Override public boolean performClick(){super.performClick();return true;}
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);
        c.drawColor(BG);
        float availableW=getWidth()-getPaddingLeft()-getPaddingRight();
        float availableH=getHeight()-getPaddingTop()-getPaddingBottom();
        if(availableW<=0||availableH<=0)return;
        float scale=Math.min(availableW/WIDTH,availableH/HEIGHT);
        int save=c.save();
        c.translate(getPaddingLeft()+(availableW-WIDTH*scale)/2,
                    getPaddingTop()+(availableH-HEIGHT*scale)/2);
        c.scale(scale,scale);
        int tachSave=c.save();
        c.translate(0,TACH_TOP_SHIFT);
        drawTach(c);
        c.restoreToCount(tachSave);
        drawFields(c);
        c.restoreToCount(save);
    }
    private void stroke(Canvas c,Path p,int color,float width){
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeCap(Paint.Cap.BUTT);
        paint.setStrokeJoin(Paint.Join.ROUND);paint.setStrokeWidth(width);paint.setColor(color);
        c.drawPath(p,paint);paint.setStyle(Paint.Style.FILL);
    }
    private void line(Canvas c,float x1,float y1,float x2,float y2,int color,float width){
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeCap(Paint.Cap.BUTT);
        paint.setStrokeWidth(width);paint.setColor(color);c.drawLine(x1,y1,x2,y2,paint);
        paint.setStyle(Paint.Style.FILL);
    }
    private void fillBar(Canvas c,PathMeasure measure,float fraction,int color,float width){
        fillRange(c,measure,0,fraction,color,width);
    }
    private void fillRange(Canvas c,PathMeasure measure,float from,float to,int color,float width){
        if(to<=from)return;
        float length=measure.getLength();
        segment.reset();
        if(measure.getSegment(length*from,length*to,segment,true))
            stroke(c,segment,color,width);
    }
    private void drawTach(Canvas c){
        final float tachWidth=15;
        final float redStart=MeterValues.fraction(MeterValues.RPM_REDLINE,MeterValues.RPM_MAX);
        final float rpm=MeterValues.fraction(readings.rpm,MeterValues.RPM_MAX);
        final boolean red=MeterValues.inRedline(readings.rpm);
        stroke(c,tach,TRACK,tachWidth);
        fillRange(c,tachMeasure,redStart,1,RED_TRACK,tachWidth);
        fillBar(c,tachMeasure,Math.min(rpm,redStart),FG,tachWidth);
        fillRange(c,tachMeasure,redStart,rpm,RED_ACTIVE,tachWidth);
        stroke(c,tps,TPS_TRACK,3);
        fillBar(c,tpsMeasure,MeterValues.fraction(readings.tps,MeterValues.TPS_MAX),TPS,3);
        // Equidistant graduations along the path itself, including the bend.
        float length=tachMeasure.getLength();
        for(int i=0;i<=10;i++){
            tachMeasure.getPosTan(length*i/10f,position,tangent);
            float nx=-tangent[1],ny=tangent[0];
            float x=position[0],y=position[1],half=tachWidth/2;
            if(i>0&&i<10)line(c,x-nx*half,y-ny*half,x+nx*half,y+ny*half,BG,1.3f);
            float lx=x-nx*13,ly=y-ny*13;
            lx=Math.max(8,Math.min(420-RIGHT_INSET,lx));
            text(c,Integer.toString(i),lx,Math.max(10,ly+3),10,
                 i*1000>=MeterValues.RPM_REDLINE?RED_LABEL:MUTED,false,Paint.Align.CENTER);
        }
        text(c,"×1000 rpm",418-RIGHT_INSET,47,10,MUTED,false,Paint.Align.RIGHT);
        String tpsText="TPS "+MeterValues.format(readings.tps,1,false)+(Double.isFinite(readings.tps)?"%":"");
        text(c,tpsText,419-RIGHT_INSET,70,15,Double.isFinite(readings.tps)?TPS:STALE,true,Paint.Align.RIGHT);
        combo(c,MeterValues.format(readings.rpm,0,true),"rpm",215,76,40,13,205,
              !Double.isFinite(readings.rpm)?STALE:red?RED_ACTIVE:FG,Paint.Align.CENTER);
        if(!readings.id1Fresh)text(c,"データ待機",8,79,11,STALE,false,Paint.Align.LEFT);
    }
    private void drawFields(Canvas c){
        // Preserve only the boundary separating the compact left column.
        line(c,140,90,140,180,DIVIDER,0.8f);
        compactValue(c,"水温",readings.water,0,false,"°C",109);
        compactValue(c,"電圧",readings.voltage,2,false,"V",144);
        compactValue(c,"",readings.odo,1,true,"km",179);

        switch(page){
            case 1:
                field(c,"ISC開度",readings.isc,1,"%",150,99,126,130,false);
                field(c,"TPS電圧",readings.tpsVoltage,3,"V",RIGHT_X,99,126,127,false);
                field(c,"大気圧",readings.barometric,1,"kPa",150,147,177,130,false);
                field(c,"エンジン負荷",readings.load,1,"%",RIGHT_X,147,177,RIGHT_VALUE_WIDTH,false);
                break;
            case 2:
                field(c,"STFT",readings.stft,2,"%",150,99,126,130,true);
                field(c,"O2センサー電圧",readings.oxygenVoltage,3,"V",RIGHT_X,99,126,127,false);
                field(c,"LTFT",readings.ltft,2,"%",150,147,177,130,true);
                field(c,"総合燃料補正率",readings.fuelTrim,2,"%",RIGHT_X,147,177,RIGHT_VALUE_WIDTH,true);
                break;
            case ACCEL_PAGE:
                drawAcceleration(c);
                break;
            default:
                field(c,"吸気管圧",readings.map,1,"kPa",150,99,126,130,false);
                field(c,"点火時期",readings.ignition,0,"°",RIGHT_X,99,126,127,false);
                field(c,"燃料噴射時間",readings.injection,1,"ms",150,147,177,130,false);
                label(c,"燃料制御",RIGHT_X,147);
                String loop=MeterValues.loopText(readings.loop);
                int color=!Double.isFinite(readings.loop)?STALE:
                    readings.loop==2?TPS:(readings.loop==8||readings.loop==16)?ALERT:FG;
                fitText(c,loop,RIGHT_X,177,28,RIGHT_VALUE_WIDTH,color,true,Paint.Align.LEFT);
        }
        drawButton(c,nextButton,true,pressed==NEXT);
        line(c,397,167,402,171.5f,FG,1.6f);
        line(c,402,171.5f,397,176,FG,1.6f);
    }
    private void field(Canvas c,String name,double n,int decimals,String unit,float x,float labelY,float numberY,float width,boolean signed){
        label(c,name,x,labelY);
        if(signed)combo(c,MeterValues.signed(n),unit,x,numberY,28,12,width,
                Double.isFinite(n)?FG:STALE,Paint.Align.LEFT);
        else value(c,n,decimals,false,unit,x,numberY,28,width,Paint.Align.LEFT);
    }
    private void drawButton(Canvas c,RectF bounds,boolean enabled,boolean down){
        paint.setStyle(Paint.Style.FILL);paint.setColor(down?0xff45616a:enabled?0xff29373f:0xff151e24);
        c.drawRoundRect(bounds,3,3,paint);
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(0.7f);paint.setColor(enabled?0xff52636d:0xff2b363f);
        c.drawRoundRect(bounds,3,3,paint);paint.setStyle(Paint.Style.FILL);
    }
    private void drawAcceleration(Canvas c){
        combo(c,AccelerationRuns.seconds(acceleration.elapsed),"s",150,104,22,10,92,FG,Paint.Align.LEFT);
        String status;int stateColor=MUTED;
        switch(acceleration.state){
            case WAIT_ZERO:status="車速0待ち";stateColor=TPS;break;
            case ARMED:status="発進待ち";stateColor=TPS;break;
            case RUNNING:status="計測中";stateColor=TPS;break;
            case COMPLETE:status="計測終了";break;
            case INTERRUPTED:status="計測中断";stateColor=ALERT;break;
            default:status=canStart?"計測待ち":"データ待ち";
        }
        text(c,status,246,102,9,stateColor,false,Paint.Align.LEFT);
        drawButton(c,startButton,canStart,pressed==START);
        text(c,"START",395,100.5f,8.5f,canStart?FG:STALE,true,Paint.Align.CENTER);
        final float speedRight=177;
        final float[] right={214,251,288,325,362};
        text(c,"km/h",speedRight,117,9,MUTED,false,Paint.Align.RIGHT);
        for(int col=0;col<AccelerationRuns.HISTORY;col++){
            AccelerationRuns.Run run=acceleration.run(col);
            if(run!=null)text(c,AccelerationRuns.runLabel(run.number),right[col],117,9,col==0?TPS:MUTED,col==0,Paint.Align.RIGHT);
            for(int row=0;row<AccelerationRuns.TARGETS.length;row++){
                float y=128+row*10.5f;
                if(col==0)text(c,Integer.toString(AccelerationRuns.TARGETS[row]),speedRight,y,10.5f,MUTED,false,Paint.Align.RIGHT);
                long t=run==null?-1:run.split(row);
                if(col==0||run!=null)fitText(c,AccelerationRuns.seconds(t),right[col],y,10.5f,35,
                        t<0?STALE:col==0?FG:MUTED,col==0,Paint.Align.RIGHT);
            }
        }
    }
    private void compactValue(Canvas c,String name,double n,int decimals,boolean grouping,String unit,float y){
        final float labelX=8,numberRight=111,unitX=115;
        float left=labelX;
        if(!name.isEmpty()){
            label(c,name,labelX,y-3);
            left+=measure(name,11,false)+5;
        }
        int color=Double.isFinite(n)?FG:STALE;
        // All three numbers share a 25px nominal size and a fixed right edge;
        // reduce only an unusually long reading so it cannot collide with a label.
        fitText(c,MeterValues.format(n,decimals,grouping),numberRight,y,25,
                numberRight-left,color,true,Paint.Align.RIGHT);
        text(c,unit,unitX,y-1,11,color==STALE?STALE:MUTED,false,Paint.Align.LEFT);
    }
    private void label(Canvas c,String label,float x,float y){text(c,label,x,y,11,MUTED,false,Paint.Align.LEFT);}
    private void value(Canvas c,double n,int decimals,boolean grouping,String unit,float x,float y,float size,float maxWidth,Paint.Align align){
        combo(c,MeterValues.format(n,decimals,grouping),unit,x,y,size,12,maxWidth,
              Double.isFinite(n)?FG:STALE,align);
    }
    private float measure(String text,float size,boolean bold){
        paint.setTypeface(bold?BOLD:REGULAR);
        paint.setTextSize(size);
        return paint.measureText(text);
    }
    private void combo(Canvas c,String number,String unit,float x,float y,float size,float unitSize,float maxWidth,int color,Paint.Align align){
        float gap=4;
        float numberW=measure(number,size,true),unitW=measure(unit,unitSize,false);
        float total=numberW+gap+unitW;
        if(total>maxWidth){
            float scale=maxWidth/total;
            size*=scale;unitSize*=scale;gap*=scale;
            numberW=measure(number,size,true);unitW=measure(unit,unitSize,false);
            total=numberW+gap+unitW;
        }
        float left=align==Paint.Align.RIGHT?x-total:align==Paint.Align.CENTER?x-total/2:x;
        text(c,number,left,y,size,color,true,Paint.Align.LEFT);
        text(c,unit,left+numberW+gap,y,unitSize,color==STALE?STALE:MUTED,false,Paint.Align.LEFT);
    }
    private void fitText(Canvas c,String value,float x,float y,float size,float maxWidth,int color,boolean bold,Paint.Align align){
        float width=measure(value,size,bold);
        if(width>maxWidth)size*=maxWidth/width;
        text(c,value,x,y,size,color,bold,align);
    }
    private void text(Canvas c,String text,float x,float y,float size,int color,boolean bold,Paint.Align align){
        paint.setStyle(Paint.Style.FILL);paint.setTypeface(bold?BOLD:REGULAR);
        paint.setTextSize(size);paint.setColor(color);paint.setTextAlign(align);
        c.drawText(text,x,y,paint);
    }
}
