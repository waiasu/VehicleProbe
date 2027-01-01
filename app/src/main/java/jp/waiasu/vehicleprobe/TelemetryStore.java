package jp.waiasu.vehicleprobe;

import java.io.*;
import java.util.*;

/** Versioned fixed-size raw log. Single writer; readers use immutable prefix snapshots. */
final class TelemetryStore {
    static final int SIZE=48, HEADER=16, MAGIC=0x56504c31, VERSION=1;
    static final long LIMIT=128L*1024*1024, SEGMENT=2L*1024*1024;
    static final int ID1=1, ID72=2, BREAK=4;
    static final class Sample {
        final long time;
        final byte[] id1,id72;
        final int flags,interval;
        Sample(long t,byte[] a,byte[] b,int flags,int interval){
            time=t;id1=a;id72=b;this.flags=flags;this.interval=interval;
        }
        boolean discontinuity(){return (flags&BREAK)!=0;}
        double value(int n){return MonitorValues.numeric(n,id1,id72);}
    }
    static final class Part {
        final File file;final long count,first,last;
        Part(File f,long c,long a,long b){file=f;count=c;first=a;last=b;}
    }
    static final class Snapshot {
        final List<Part> parts;final long first,last,bytes,count;
        Snapshot(List<Part> p){
            parts=Collections.unmodifiableList(p);
            long a=Long.MAX_VALUE,b=Long.MIN_VALUE,c=0,d=0;
            for(Part s:p){a=Math.min(a,s.first);b=Math.max(b,s.last);c+=s.count;d+=HEADER+s.count*SIZE;}
            first=c==0?0:a;last=c==0?0:b;count=c;bytes=d;
        }
    }
    private final File dir;private final long limit,segment;
    private final ArrayList<Part> parts=new ArrayList<>();
    private long sequence,used;private boolean newPart=true;
    TelemetryStore(File dir)throws IOException{this(dir,LIMIT,SEGMENT);}
    TelemetryStore(File dir,long limit,long segment)throws IOException{
        if(segment<HEADER+SIZE||limit<segment)throw new IllegalArgumentException();
        this.dir=dir;this.limit=limit;this.segment=segment;
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("log directory");
        File[] files=dir.listFiles((d,n)->n.matches("telemetry-[0-9]{20}\\.vpl"));
        if(files==null)throw new IOException("list log directory");
        Arrays.sort(files,Comparator.comparing(File::getName));
        for(File f:files){
            sequence=Math.max(sequence,Long.parseLong(f.getName().substring(10,30))+1);
            Part p=null;
            try(RandomAccessFile r=new RandomAccessFile(f,"rw")){
                if(r.length()>=HEADER&&r.readInt()==MAGIC&&r.readInt()==VERSION&&r.readInt()==SIZE){
                    long count=(r.length()-HEADER)/SIZE;
                    if(count>0){
                        long len=HEADER+count*SIZE;
                        if(r.length()!=len)r.setLength(len);
                        long a=timeAt(r,0),b=timeAt(r,count-1);
                        if(b>=a)p=new Part(f,count,a,b);
                    }
                }
            }
            if(p!=null){parts.add(p);used+=HEADER+p.count*SIZE;}
            else if(!f.delete())throw new IOException("invalid log file");
        }
        trim(0);
    }
    private long length(Part p){return HEADER+p.count*SIZE;}
    private void trim(long extra)throws IOException{
        while(used+extra>limit&&!parts.isEmpty()){
            Part p=parts.get(0);
            if(!p.file.delete()&&p.file.exists())throw new IOException("rotate log");
            parts.remove(0);used-=length(p);
        }
    }
    synchronized Snapshot snapshot(){return new Snapshot(new ArrayList<>(parts));}
    synchronized void clear()throws IOException{
        // Keep monotonically increasing names so existing readers never see unrelated new records.
        while(!parts.isEmpty()){
            Part p=parts.get(0);
            if(!p.file.delete()&&p.file.exists())throw new IOException("delete log");
            parts.remove(0);used-=length(p);
        }
        newPart=true;
    }
    synchronized void append(long time,byte[] a,byte[] b,int interval,boolean boundary)throws IOException{
        if(a!=null&&a.length!=33)a=null;
        if(b!=null&&b.length!=4)b=null;
        if(a==null&&b==null)return;
        Part last=parts.isEmpty()?null:parts.get(parts.size()-1);
        boolean clockStep=last!=null&&time<last.last;
        boolean rotate=newPart||last==null||clockStep||length(last)+SIZE>segment||used+SIZE>limit;
        boolean gap=boundary||newPart||last==null||clockStep||time-last.last>Math.max(350,interval*3L);
        byte[] bytes=new byte[SIZE]; // zero padding, never a stale value
        for(int i=0;i<8;i++)bytes[i]=(byte)(time>>>(56-8*i));
        if(a!=null)System.arraycopy(a,0,bytes,8,33);
        if(b!=null)System.arraycopy(b,0,bytes,41,4);
        bytes[45]=(byte)((a!=null?ID1:0)|(b!=null?ID72:0)|(gap?BREAK:0));
        bytes[46]=(byte)(interval==100?1:interval==500?2:3);
        if(rotate){
            trim(HEADER+SIZE);
            File f=new File(dir,String.format(Locale.US,"telemetry-%020d.vpl",sequence++));
            try(DataOutputStream out=new DataOutputStream(new FileOutputStream(f))){
                out.writeInt(MAGIC);out.writeInt(VERSION);out.writeInt(SIZE);out.writeInt(0);out.write(bytes);
            }catch(IOException e){f.delete();throw e;}
            parts.add(new Part(f,1,time,time));used+=HEADER+SIZE;newPart=false;
        }else{
            long before=length(last);
            try(RandomAccessFile out=new RandomAccessFile(last.file,"rw")){
                try{out.seek(before);out.write(bytes);}
                catch(IOException e){try{out.setLength(before);}catch(IOException suppressed){e.addSuppressed(suppressed);}throw e;}
            }
            parts.set(parts.size()-1,new Part(last.file,last.count+1,last.first,time));used+=SIZE;
        }
    }
    static long timeAt(RandomAccessFile f,long index)throws IOException{
        f.seek(HEADER+index*SIZE);return f.readLong();
    }
    static long lowerBound(RandomAccessFile f,long count,long time)throws IOException{
        long a=0,b=count;
        while(a<b){long m=(a+b)>>>1;if(timeAt(f,m)<time)a=m+1;else b=m;}return a;
    }
    static Sample decode(byte[] raw){
        long t=0L;for(int i=0;i<8;i++)t=(t<<8)|(raw[i]&255L);
        int flags=raw[45]&255;
        return new Sample(t,(flags&ID1)!=0?Arrays.copyOfRange(raw,8,41):null,
            (flags&ID72)!=0?Arrays.copyOfRange(raw,41,45):null,flags,raw[46]==1?100:raw[46]==2?500:1000);
    }
    static Sample at(RandomAccessFile f,long index)throws IOException{
        byte[] b=new byte[SIZE];f.seek(HEADER+index*SIZE);f.readFully(b);return decode(b);
    }
}
