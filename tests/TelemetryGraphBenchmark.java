package jp.waiasu.vehicleprobe;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Optional host benchmark, synthetic 100ms records, near maximum 128 MiB. */
public final class TelemetryGraphBenchmark {
    public static void main(String[] args)throws Exception{
        File dir=Files.createTempDirectory("vehicle-graph-bench").toFile();
        try{
            long base=1700000000000L,seq=0,n=0;
            int per=(int)((TelemetryStore.SEGMENT-TelemetryStore.HEADER)/TelemetryStore.SIZE);
            while((seq+1)*TelemetryStore.SEGMENT<=TelemetryStore.LIMIT){
                File f=new File(dir,String.format(Locale.US,"telemetry-%020d.vpl",seq++));
                try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(f),65536))){
                    out.writeInt(TelemetryStore.MAGIC);out.writeInt(TelemetryStore.VERSION);out.writeInt(TelemetryStore.SIZE);out.writeInt(0);
                    byte[] raw=new byte[48];System.arraycopy(ProtocolFixture.RAW,0,raw,8,33);raw[45]=3;raw[46]=1;
                    for(int i=0;i<per;i++){
                        long t=base+n*100;for(int j=0;j<8;j++)raw[j]=(byte)(t>>>(56-8*j));
                        int rpm=n==1234567?9000:1500+(int)(n%200);
                        raw[8]=(byte)(rpm>>8);raw[9]=(byte)rpm;
                        out.write(raw);n++;
                    }
                }
            }
            TelemetryStore.Snapshot s=new TelemetryStore(dir).snapshot();
            boolean[] chosen=new boolean[19];Arrays.fill(chosen,true);
            LogGraphReader r=new LogGraphReader();
            System.out.printf(Locale.US,"%.1f MiB, %,d samples%n",s.bytes/1048576.0,s.count);
            for(int i=0;i<3;i++){
                long a=i==0?s.last-600000:s.first;
                long start=System.nanoTime();
                LogGraphReader.Plot p=r.read(s,a,s.last,440,chosen,()->false);
                double peak=0;for(LogGraphReader.Envelope v:p.bins)if(v!=null)peak=Math.max(peak,v.high[0]);
                if(i>0&&(p.samples!=s.count||peak!=9000))throw new AssertionError("range extrema/count");
                System.out.printf(Locale.US,"%s: %.1f ms, %,d records, peak %.0f%n",i==0?"latest 10 min":i==1?"full cold":"full cached",(System.nanoTime()-start)/1e6,p.samples,peak);
            }
        }finally{TelemetryLogTest.remove(dir);}
    }
}
