package jp.waiasu.vehicleprobe;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.Typeface;
import android.view.View;

/** Fixed 480x234 reference layout, centered and scaled from the actual view bounds. */
final class MeterView extends View {
    static final float WIDTH=480,HEIGHT=234;
    private static final int BG=0xff101419,FG=0xfff1f5f9,MUTED=0xffadb9c3,
        TRACK=0xff34404a,TPS_TRACK=0xff29463f,TPS=0xff63e4c5,STALE=0xff65717b,
        ALERT=0xffffbe80,DIVIDER=0xff38434c;
    private static final Typeface REGULAR=Typeface.create("sans-serif",Typeface.NORMAL);
    private static final Typeface BOLD=Typeface.create("sans-serif",Typeface.BOLD);
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tach=new Path(),tps=new Path(),segment=new Path();
    private final PathMeasure tachMeasure,tpsMeasure;
    private final float[] position=new float[2],tangent=new float[2];
    private MeterValues readings=MeterValues.EMPTY;

    MeterView(Context context){
        super(context);
        setBackgroundColor(BG);
        setContentDescription("メーターモード：エンジン回転数、スロットル開度、水温、電圧、総走行距離、吸気管圧、点火時期、燃料噴射時間、燃料システム状態");
        // A rising left section becomes a straight high-RPM strip, unlike a circular dial.
        tach.moveTo(20,84);
        tach.lineTo(79,45);
        tach.quadTo(109,25,155,25);
        tach.lineTo(460,25);
        tps.set(tach);tps.offset(0,16);
        tachMeasure=new PathMeasure(tach,false);
        tpsMeasure=new PathMeasure(tps,false);
    }
    void update(MeterValues next){
        if(!readings.same(next)){readings=next;invalidate();}
    }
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
        drawTach(c);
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
        if(fraction<=0)return;
        segment.reset();
        if(measure.getSegment(0,measure.getLength()*fraction,segment,true))
            stroke(c,segment,color,width);
    }
    private void drawTach(Canvas c){
        stroke(c,tach,TRACK,18);
        fillBar(c,tachMeasure,MeterValues.fraction(readings.rpm,MeterValues.RPM_MAX),FG,18);
        stroke(c,tps,TPS_TRACK,3);
        fillBar(c,tpsMeasure,MeterValues.fraction(readings.tps,MeterValues.TPS_MAX),TPS,3);
        // Equidistant marks along the actual path; only the tachometer has graduations.
        float length=tachMeasure.getLength();
        for(int i=0;i<=10;i++){
            tachMeasure.getPosTan(length*i/10f,position,tangent);
            float nx=-tangent[1],ny=tangent[0];
            float x=position[0],y=position[1];
            if(i>0&&i<10)line(c,x-nx*9,y-ny*9,x+nx*9,y+ny*9,BG,1.5f);
            float lx=x-nx*15,ly=y-ny*15;
            // Keep the endpoint labels inside the 480px reference window.
            lx=Math.max(13,Math.min(468,lx));
            text(c,Integer.toString(i),lx,ly+3,11,MUTED,false,Paint.Align.CENTER);
        }
        text(c,"×1000 rpm",460,57,10,MUTED,false,Paint.Align.RIGHT);
        String tpsText="TPS "+MeterValues.format(readings.tps,1,false)+(Double.isFinite(readings.tps)?"%":"");
        text(c,tpsText,460,72,14,Double.isFinite(readings.tps)?TPS:STALE,true,Paint.Align.RIGHT);
        combo(c,MeterValues.format(readings.rpm,0,true),"rpm",277,99,43,14,230,
              Double.isFinite(readings.rpm)?FG:STALE,Paint.Align.CENTER);
        if(!readings.id1Fresh)text(c,"データ待機",166,80,12,STALE,false,Paint.Align.LEFT);
    }
    private void drawFields(Canvas c){
        line(c,170,114,170,222,DIVIDER,1);
        label(c,"水温",18,120);
        value(c,readings.water,0,false,"°C",153,138,26,136,Paint.Align.RIGHT);
        label(c,"電圧",18,156);
        value(c,readings.voltage,2,false,"V",153,174,25,136,Paint.Align.RIGHT);
        label(c,"ODO",18,194);
        value(c,readings.odo,1,true,"km",153,217,24,136,Paint.Align.RIGHT);

        label(c,"吸気管圧",188,120);
        value(c,readings.map,1,false,"kPa",188,154,28,145,Paint.Align.LEFT);
        label(c,"点火時期",346,120);
        value(c,readings.ignition,0,false,"°",346,154,28,121,Paint.Align.LEFT);
        label(c,"燃料噴射時間",188,183);
        value(c,readings.injection,1,false,"ms",188,217,28,145,Paint.Align.LEFT);
        label(c,"燃料制御",346,183);
        String loop=MeterValues.loopText(readings.loop);
        int color=!Double.isFinite(readings.loop)?STALE:
            readings.loop==2?TPS:(readings.loop==8||readings.loop==16)?ALERT:FG;
        fitText(c,loop,346,217,28,121,color,true,Paint.Align.LEFT);
    }
    private void label(Canvas c,String label,float x,float y){text(c,label,x,y,12,MUTED,false,Paint.Align.LEFT);}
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
