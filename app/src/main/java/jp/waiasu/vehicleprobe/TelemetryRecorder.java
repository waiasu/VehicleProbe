package jp.waiasu.vehicleprobe;

import android.content.Context;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** Independent bounded writer: disk stalls never block Bluetooth/UI callbacks. */
final class TelemetryRecorder {
    private static TelemetryRecorder instance;
    static synchronized TelemetryRecorder get(Context c){
        if(instance==null)instance=new TelemetryRecorder(new File(c.getApplicationContext().getFilesDir(),"telemetry"));
        return instance;
    }
    private final File dir;
    private TelemetryStore store;
    private final ThreadPoolExecutor writer=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(1024),r->{Thread t=new Thread(r,"vehicle-telemetry");t.setDaemon(true);return t;});
    private final AtomicLong drops=new AtomicLong();
    private volatile String error="";
    private boolean breakNext=true;
    private TelemetryRecorder(File d){dir=d;}
    private synchronized TelemetryStore store()throws IOException{
        if(store==null)store=new TelemetryStore(dir);return store;
    }
    void append(long time,byte[] a,byte[] b,int interval,boolean boundary){
        final byte[] x=a==null?null:a.clone(),y=b==null?null:b.clone();
        try{writer.execute(()->{
            try{
                boolean gap=boundary||breakNext;
                store().append(time,x,y,interval,gap);
                breakNext=false;error="";
            }catch(Exception e){breakNext=true;drops.incrementAndGet();error=e.toString();}
        });}catch(RejectedExecutionException e){drops.incrementAndGet();error="記録待ち行列が満杯";}
    }
    TelemetryStore.Snapshot snapshot()throws IOException{return store().snapshot();}
    void clear(Consumer<Exception> done){
        try{writer.execute(()->{
            Exception failure=null;
            try{store().clear();breakNext=true;drops.set(0);error="";}
            catch(Exception e){failure=e;error=e.toString();}
            done.accept(failure);
        });}catch(RejectedExecutionException e){done.accept(e);}
    }
    String status(){return "車両ログ / 欠落 "+drops.get()+" 件"+(error.isEmpty()?"":" / "+error);}
}
