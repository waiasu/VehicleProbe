package jp.waiasu.vehicleprobe;
import java.util.Arrays;
import java.util.Locale;

/** Arrival statistics, not ECU generation timestamps: missing slots are estimates. */
final class ReceiveStats {
    private int interval=1000;
    private long count,last=-1,sum,min=Long.MAX_VALUE,max,duplicates,gaps;
    private byte[] lastRaw;
    void reset(int ms){interval=ms;count=sum=max=duplicates=gaps=0;last=-1;min=Long.MAX_VALUE;lastRaw=null;}
    void add(long now,byte[] raw){
        if(last>=0){
            long dt=Math.max(0,now-last);
            sum+=dt;min=Math.min(min,dt);max=Math.max(max,dt);
            gaps+=Math.max(0,Math.round(dt/(double)interval)-1);
            if(Arrays.equals(lastRaw,raw))duplicates++;
        }
        last=now;count++;lastRaw=raw.clone();
    }
    long count(){return count;}
    long last(){return last;}
    String summary(){
        return String.format(Locale.US,"要求 %d ms / %d 件%s / 同一値 %d / 推定欠落 %d",
          interval,count,count>1?String.format(Locale.US," / 実測 %.1f ms (min %d / max %d)",sum/(double)(count-1),min,max):"",duplicates,gaps);
    }
}
