package jp.waiasu.vehicleprobe;

import java.io.*;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Range lookup and pixel-envelope downsampling, preserving min/max and discontinuities.
 * Full blocks are cached; the mutable tail is always read directly. */
final class LogGraphReader {
    private static final int BLOCK=256,N=MonitorValues.LABELS.length;
    private final LinkedHashMap<String,Envelope> cache=new LinkedHashMap<String,Envelope>(128,0.75f,true){
        private static final long serialVersionUID=1L;
        @Override protected boolean removeEldestEntry(Map.Entry<String,Envelope> e){return size()>12000;}
    };
    static final class Envelope {
        final double[] low=new double[N],high=new double[N],first=new double[N],last=new double[N];
        final long[] firstTime=new long[N],lastTime=new long[N];
        final boolean[] broken=new boolean[N],missing=new boolean[N];
        long begin,end;boolean seen;
        Envelope(){Arrays.fill(low,Double.NaN);Arrays.fill(high,Double.NaN);Arrays.fill(first,Double.NaN);Arrays.fill(last,Double.NaN);}
        void accept(long time,byte[] id1,byte[] id72,int interval,boolean boundary,boolean[] selected){
            boolean gap=boundary||(seen&&(time<end||time-end>Math.max(350,interval*3L)));
            if(!seen)begin=time;seen=true;end=time;
            for(int n=0;n<N;n++){
                if(selected!=null&&!selected[n])continue;
                double v=MonitorValues.numeric(n,id1,id72);
                if(gap)broken[n]=true;
                if(Double.isNaN(v)){missing[n]=true;broken[n]=true;continue;}
                if(Double.isNaN(first[n])){first[n]=low[n]=high[n]=v;firstTime[n]=time;}
                else {low[n]=Math.min(low[n],v);high[n]=Math.max(high[n],v);}
                if(missing[n])broken[n]=true;
                last[n]=v;lastTime[n]=time;missing[n]=false;
            }
        }
        void merge(Envelope b,boolean[] selected){
            // Coalescing is confined to a single display column.
            boolean gap=seen&&(b.begin<end||b.begin-end>3000L);
            if(!seen)begin=b.begin;end=b.end;seen=true;
            for(int n=0;n<N;n++){
                if(!selected[n])continue;
                broken[n]|=b.broken[n]||gap||missing[n];
                if(Double.isNaN(b.first[n])){missing[n]=true;broken[n]=true;continue;}
                if(Double.isNaN(first[n])){first[n]=b.first[n];firstTime[n]=b.firstTime[n];low[n]=b.low[n];high[n]=b.high[n];}
                else {low[n]=Math.min(low[n],b.low[n]);high[n]=Math.max(high[n],b.high[n]);}
                last[n]=b.last[n];lastTime[n]=b.lastTime[n];missing[n]=b.missing[n];
            }
        }
    }
    static final class Plot {
        final long start,end;final Envelope[] bins;final long samples;final TelemetryStore.Snapshot snapshot;
        Plot(long a,long b,Envelope[] data,long c,TelemetryStore.Snapshot s){start=a;end=b;bins=data;samples=c;snapshot=s;}
    }
    private static int bin(long t,long a,long b,int width){
        return Math.max(0,Math.min(width-1,(int)((double)(t-a)*width/Math.max(1,b-a))));
    }
    private static Envelope bucket(Envelope[] bins,int i){
        if(bins[i]==null)bins[i]=new Envelope();return bins[i];
    }
    private static void check(BooleanSupplier cancelled)throws InterruptedIOException{
        if(cancelled.getAsBoolean()||Thread.currentThread().isInterrupted())throw new InterruptedIOException("superseded");
    }
    Plot read(TelemetryStore.Snapshot snapshot,long start,long end,int width,boolean[] selected,BooleanSupplier cancelled)throws IOException{
        if(end<=start)throw new IllegalArgumentException("invalid interval");
        width=Math.max(1,Math.min(1600,width));
        Envelope[] bins=new Envelope[width];long count=0;
        // Filename identity is monotonic, even after a manual deletion in the same process.
        ArrayList<TelemetryStore.Part> ordered=new ArrayList<>(snapshot.parts);
        ordered.sort(Comparator.comparingLong(p->p.first));
        for(TelemetryStore.Part p:ordered){
            check(cancelled);
            if(p.last<start||p.first>end)continue;
            try(RandomAccessFile f=new RandomAccessFile(p.file,"r");
                FileInputStream stream=new FileInputStream(p.file)){
                long lo=TelemetryStore.lowerBound(f,p.count,start);
                long hi=end==Long.MAX_VALUE?p.count:TelemetryStore.lowerBound(f,p.count,end+1);
                if(lo>=hi)continue;
                byte[] raw=new byte[TelemetryStore.SIZE],id1=new byte[33],id72=new byte[4];
                BufferedInputStream in=null;long next=-1;
                for(long i=lo;i<hi;){
                    if((i&63)==0||i==lo)check(cancelled);
                    long remaining=hi-i;
                    boolean whole=i%BLOCK==0&&remaining>=BLOCK;
                    if(whole){
                        String key=p.file.getName()+":"+i;
                        Envelope block=cache.get(key);
                        long a=block==null?TelemetryStore.timeAt(f,i):block.begin,b=block==null?TelemetryStore.timeAt(f,i+BLOCK-1):block.end;
                        int k=bin(a,start,end,width);
                        if(k==bin(b,start,end,width)){
                            if(block==null){
                                block=new Envelope();
                                if(next!=i){stream.getChannel().position(TelemetryStore.HEADER+i*TelemetryStore.SIZE);in=new BufferedInputStream(stream,32768);}
                                for(int j=0;j<BLOCK;j++){readFully(in,raw);acceptRaw(block,raw,id1,id72,null);}
                                next=i+BLOCK;cache.put(key,block);
                            }
                            bucket(bins,k).merge(block,selected);
                            i+=BLOCK;count+=BLOCK;continue;
                        }
                    }
                    if(next!=i){stream.getChannel().position(TelemetryStore.HEADER+i*TelemetryStore.SIZE);in=new BufferedInputStream(stream,32768);}
                    readFully(in,raw);next=i+1;
                    acceptRaw(bucket(bins,bin(rawTime(raw),start,end,width)),raw,id1,id72,selected);
                    count++;i++;
                }
            }catch(FileNotFoundException e){
                // Writer may rotate a snapshot segment before it is opened.
                if(p.file.exists())throw e;
            }
        }
        return new Plot(start,end,bins,count,snapshot);
    }
    private static long rawTime(byte[] raw){
        long t=0;for(int i=0;i<8;i++)t=(t<<8)|(raw[i]&255L);return t;
    }
    private static void acceptRaw(Envelope e,byte[] raw,byte[] id1,byte[] id72,boolean[] selected){
        int flags=raw[45]&255;
        byte[] a=null,b=null;
        if((flags&TelemetryStore.ID1)!=0){System.arraycopy(raw,8,id1,0,33);a=id1;}
        if((flags&TelemetryStore.ID72)!=0){System.arraycopy(raw,41,id72,0,4);b=id72;}
        e.accept(rawTime(raw),a,b,raw[46]==1?100:raw[46]==2?500:1000,(flags&TelemetryStore.BREAK)!=0,selected);
    }
    private static void readFully(InputStream in,byte[] raw)throws IOException{
        int n=0;while(n<raw.length){int k=in.read(raw,n,raw.length-n);if(k<0)throw new EOFException();n+=k;}
    }
    TelemetryStore.Sample nearest(TelemetryStore.Snapshot s,long target)throws IOException{
        TelemetryStore.Sample best=null;long distance=Long.MAX_VALUE;
        for(TelemetryStore.Part p:s.parts){
            if(p.first>target&&p.first-target>distance||p.last<target&&target-p.last>distance)continue;
            try(RandomAccessFile f=new RandomAccessFile(p.file,"r")){
                long i=TelemetryStore.lowerBound(f,p.count,target);
                for(long j=Math.max(0,i-1);j<Math.min(p.count,i+1);j++){
                    TelemetryStore.Sample candidate=TelemetryStore.at(f,j);
                    long d=Math.abs(candidate.time-target);
                    if(d<distance){distance=d;best=candidate;}
                }
            }catch(FileNotFoundException e){if(p.file.exists())throw e;}
        }
        // Do not silently substitute samples from another side of a connection gap.
        return best!=null&&distance<=Math.max(350,best.interval*2L)?best:null;
    }
}
