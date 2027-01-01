package jp.waiasu.vehicleprobe;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class TelemetryLogTest {
    static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    static byte[] rpm(int r){byte[] b=ProtocolFixture.RAW.clone();b[0]=(byte)(r>>8);b[1]=(byte)r;return b;}
    static void remove(File d){if(d.isDirectory())for(File f:d.listFiles())remove(f);d.delete();}
    public static void main(String[] args)throws Exception {
        File root=Files.createTempDirectory("telemetry-test").toFile();
        try{
            byte[] odo={0,0,0,123};
            File dir=new File(root,"data");
            TelemetryStore log=new TelemetryStore(dir);
            long start=1700000000000L;
            for(int i=0;i<8192;i++)log.append(start+i*100,rpm(i==500?9000:1000+i%30),i==501?null:odo,100,i==1200);
            TelemetryStore.Snapshot snap=log.snapshot();
            check(snap.count==8192&&snap.bytes==16+8192*48&&snap.first==start&&snap.last==start+819100,"record shape/time");
            TelemetryStore.Part p=snap.parts.get(0);
            try(RandomAccessFile f=new RandomAccessFile(p.file,"r")){
                check(TelemetryStore.lowerBound(f,p.count,start+50001)==501,"indexed range");
                check(TelemetryStore.at(f,500).value(0)==9000,"raw spike");
                check(Double.isNaN(TelemetryStore.at(f,501).value(18)),"no stale odometer");
                check(TelemetryStore.at(f,1200).discontinuity(),"explicit boundary");
                check(TelemetryStore.at(f,500).value(18)==12.3,"odo");
            }
            boolean[] selected=new boolean[19];selected[0]=selected[18]=true;
            LogGraphReader r=new LogGraphReader();
            for(int width:new int[]{1,3,25,500,1600}){
                LogGraphReader.Plot plot=r.read(snap,start,snap.last,width,selected,()->false);
                check(plot.samples==8192,"count "+width);
                double max=0;boolean missing=false;
                for(LogGraphReader.Envelope b:plot.bins)if(b!=null){max=Math.max(max,b.high[0]);missing|=b.broken[18];}
                check(max==9000,"spike kept "+width);check(missing,"missing marker "+width);
            }
            LogGraphReader.Plot sub=r.read(snap,start+50000,start+50200,500,selected,()->false);
            check(sub.samples==3,"inclusive range");
            check(r.nearest(snap,start+50001).value(0)==9000,"cursor exact sample");
            check(r.nearest(snap,start-10000)==null,"empty cursor");
            log.append(start+2000000,null,odo,100,true);
            snap=log.snapshot();check(r.nearest(snap,start+1500000)==null,"cursor gap");
            LogGraphReader.Plot gap=r.read(snap,start,start+2000000,400,selected,()->false);
            check(gap.bins[399].broken[18]&&Double.isNaN(gap.bins[399].first[0]),"disconnect + ID72 only");
            // Simulate truncated final sample after crash; reopen must truncate only the incomplete tail.
            File tail=snap.parts.get(snap.parts.size()-1).file;
            try(FileOutputStream out=new FileOutputStream(tail,true)){out.write(new byte[13]);}
            TelemetryStore recovered=new TelemetryStore(dir);
            check(recovered.snapshot().count==8193&&tail.length()==16+8193L*48,"recover incomplete tail");
            recovered.append(start-10000,rpm(7),odo,100,false);
            check(recovered.snapshot().parts.size()==2&&recovered.snapshot().first==start-10000,"clock rollback splits part");
            long firstId=Long.parseLong(recovered.snapshot().parts.get(1).file.getName().substring(10,30));
            recovered.clear();check(recovered.snapshot().count==0,"clear");
            recovered.append(start,rpm(99),odo,100,false);
            check(Long.parseLong(recovered.snapshot().parts.get(0).file.getName().substring(10,30))>firstId,"no filename reuse after clear");
            long segment=16+5*48,limit=segment*3;
            TelemetryStore tiny=new TelemetryStore(new File(root,"rotate"),limit,segment);
            for(int i=0;i<100;i++){
                tiny.append(start+i*100,rpm(i),odo,100,false);
                check(tiny.snapshot().bytes<=limit,"strict cap");
            }
            TelemetryStore.Snapshot tailSnap=tiny.snapshot();
            check(tailSnap.count==15&&tailSnap.first==start+8500&&tailSnap.last==start+9900,"oldest deleted");
            check(LoggerSettings.valid(-25,25)&&!LoggerSettings.valid(1,1)&&!LoggerSettings.valid(Double.NaN,1),"valid ranges");
            check(LoggerSettings.normalize(-40,-25,25)==0&&LoggerSettings.normalize(0,-25,25)==0.5&&LoggerSettings.normalize(40,-25,25)==1,"normalization");
            check(TelemetryStore.LIMIT==128L*1024*1024,"capacity");
            System.out.println("TelemetryLogTest PASS");
        }finally{remove(root);}
    }
}
