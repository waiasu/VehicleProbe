package jp.waiasu.vehicleprobe;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.zip.*;

final class SessionLog {
    private final File dir, exportDir;
    private final String id;
    // Shared worker prevents races when a stopped service is replaced while older jobs finish.
    private static final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,0L,TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(4096),r->{Thread t=new Thread(r,"vehicle-log");t.setDaemon(true);return t;});
    private static final long SEGMENT=2L*1024*1024, LIMIT=16L*1024*1024;
    private final AtomicLong dropped=new AtomicLong();
    private SegmentRing ring;
    SessionLog(Context context) {
        dir=new File(context.getFilesDir(),"diagnostics");
        exportDir=new File(context.getCacheDir(),"exports");
        id=new SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.US).format(new Date());
    }
    private SegmentRing ring()throws IOException{
        if(ring==null)ring=new SegmentRing(dir,"session-"+id,SEGMENT,LIMIT);
        return ring;
    }
    private byte[] bytes(String line){return (line+"\n").getBytes(StandardCharsets.UTF_8);}
    private void flushDropped()throws IOException{
        long n=dropped.getAndSet(0);
        if(n!=0)ring().append(bytes("[LOG_OVERFLOW] dropped="+n));
    }
    void append(String line) {
        try{worker.execute(()->{
            try{flushDropped();ring().append(bytes(line));}
            catch(IOException e){android.util.Log.e("VehicleProbe","Log write failed",e);}
        });}catch(RejectedExecutionException e){dropped.incrementAndGet();}
    }
    void export(String summary, Consumer<File> done, Consumer<Exception> fail) {
        try{worker.execute(()->{
            File zip=null;
            try {
                flushDropped();
                if(!exportDir.isDirectory()&&!exportDir.mkdirs())throw new IOException("Exports directory");
                String now=new SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.US).format(new Date());
                zip=new File(exportDir,"VehicleProbe-diagnostic-"+now+".zip");
                try(ZipOutputStream out=new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(zip)))){
                    out.putNextEntry(new ZipEntry("summary.txt"));
                    out.write(("Vehicle Probe 0.10.0\nAndroid "+Build.VERSION.RELEASE+" / API "+Build.VERSION.SDK_INT+"\nDevice "+Build.MANUFACTURER+" "+Build.MODEL+"\n"+summary+"\nExport uptime "+SystemClock.elapsedRealtime()+" ms\n").getBytes(StandardCharsets.UTF_8));
                    out.closeEntry();
                    for(File file:ring().files()){
                        out.putNextEntry(new ZipEntry(file.getName()));
                        try(FileInputStream in=new FileInputStream(file)){
                            byte[] buf=new byte[16384];int count;while((count=in.read(buf))>0)out.write(buf,0,count);
                        }
                        out.closeEntry();
                    }
                }
                File[] old=exportDir.listFiles((d,n)->n.startsWith("VehicleProbe-diagnostic-")&&n.endsWith(".zip"));
                if(old!=null){Arrays.sort(old,Comparator.comparingLong(File::lastModified).reversed());for(int i=4;i<old.length;i++)if(!old[i].equals(zip))old[i].delete();}
                done.accept(zip);
            }catch(Exception ex){if(zip!=null)zip.delete();fail.accept(ex);}
        });}catch(RejectedExecutionException ex){fail.accept(ex);}
    }
    void close(){/* queued logs finish on shared worker */}
}
