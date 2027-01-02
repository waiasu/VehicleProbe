package jp.waiasu.vehicleprobe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * One-shot zero-start acceleration measurement. All calls are serialized by the
 * monitor's main looper; timestamps are monotonic ID1 receipt times in ms.
 * Only completed runs are retained (most recent first).
 */
final class AccelerationRuns {
    static final int[] TARGETS={20,40,60,80,100,120};
    static final int HISTORY=5;
    enum State { IDLE, WAIT_ZERO, ARMED, RUNNING, COMPLETE, INTERRUPTED }
    static final class Run {
        final int number;
        final long duration;
        private final long[] splits;
        Run(int number,long duration,long[] splits){
            this.number=number;this.duration=duration;this.splits=splits.clone();
        }
        long split(int index){return splits[index];}
        boolean same(Run r){
            return r!=null&&number==r.number&&duration==r.duration&&Arrays.equals(splits,r.splits);
        }
    }
    static final class Snapshot {
        static final Snapshot EMPTY=new Snapshot(State.IDLE,0,new Run[HISTORY]);
        final State state;
        final long elapsed;
        private final Run[] runs;
        Snapshot(State state,long elapsed,Run[] runs){this.state=state;this.elapsed=elapsed;this.runs=runs.clone();}
        Run run(int column){return runs[column];}
        boolean same(Snapshot s){
            if(state!=s.state||elapsed/10!=s.elapsed/10)return false;
            for(int i=0;i<runs.length;i++){
                Run a=runs[i],b=s.runs[i];
                if(a==null?b!=null:!a.same(b))return false;
            }
            return true;
        }
    }
    private final List<Run> history=new ArrayList<>();
    private final long[] splits=new long[TARGETS.length];
    private State state=State.IDLE;
    private long lastAt=-1,startAt=-1,firstDropAt=-1;
    private double lastSpeed,peak;
    private int number,dropCount;

    AccelerationRuns(String saved){
        restore(saved);state=history.isEmpty()?State.IDLE:State.COMPLETE;
        Arrays.fill(splits,-1);
    }
    private int nextNumber(){return history.isEmpty()?1:history.get(0).number%99+1;}
    boolean busy(){return state==State.WAIT_ZERO||state==State.ARMED||state==State.RUNNING;}
    static long maxGap(int interval){return Math.max(500L,interval*3L);}
    static boolean validSpeed(double speed){return Double.isFinite(speed)&&speed>=0&&speed<=254;}
    boolean arm(double speed,long at){
        if(busy()||!validSpeed(speed)||at<0)return false;
        number=nextNumber();lastAt=at;lastSpeed=speed;peak=0;startAt=-1;
        firstDropAt=-1;dropCount=0;Arrays.fill(splits,-1);
        state=speed==0?State.ARMED:State.WAIT_ZERO;
        return true;
    }
    void interrupt(){
        if(busy()){state=State.INTERRUPTED;lastAt=startAt=-1;}
    }
    void checkGap(long now,int interval){
        if(busy()&&lastAt>=0&&now-lastAt>maxGap(interval))interrupt();
    }
    /** Returns true exactly once when a run finishes and must be persisted. */
    boolean sample(long at,double speed,int interval){
        if(!busy())return false;
        if(!validSpeed(speed)||at<lastAt||at-lastAt>maxGap(interval)){interrupt();return false;}
        if(state==State.WAIT_ZERO){
            if(speed==0)state=State.ARMED;
            lastAt=at;lastSpeed=speed;return false;
        }
        if(state==State.ARMED){
            if(speed==0){lastAt=at;lastSpeed=0;return false;}
            // Start at the last zero sample, bounding launch-time error by the
            // receipt interval rather than the screen refresh frequency.
            startAt=lastAt;state=State.RUNNING;peak=0;
        }
        if(speed>lastSpeed){
            for(int i=0;i<TARGETS.length;i++){
                int target=TARGETS[i];
                if(splits[i]<0&&lastSpeed<target&&speed>=target){
                    double fraction=(target-lastSpeed)/(speed-lastSpeed);
                    splits[i]=Math.max(0,Math.round((lastAt-startAt)+(at-lastAt)*fraction));
                }
            }
        }
        if(speed>=peak){
            peak=speed;dropCount=0;firstDropAt=-1;
        }else{
            if(dropCount++==0)firstDropAt=at;
            if(dropCount>=2){
                long duration=Math.max(0,firstDropAt-startAt);
                // Stop the clock at the first confirmed lower-speed sample,
                // not the later confirmation sample.
                Run run=new Run(number,duration,splits);
                history.add(0,run);
                while(history.size()>HISTORY)history.remove(history.size()-1);
                state=State.COMPLETE;lastAt=at;lastSpeed=speed;return true;
            }
        }
        lastAt=at;lastSpeed=speed;return false;
    }
    Snapshot snapshot(long now){
        Run[] columns=new Run[HISTORY];
        long elapsed=0;
        int offset=0;
        if(busy()){
            if(state==State.RUNNING)elapsed=Math.max(0,now-startAt);
            columns[0]=new Run(number,elapsed,splits);offset=1;
        }else if(!history.isEmpty())elapsed=history.get(0).duration;
        for(int i=0;i<history.size()&&i+offset<HISTORY;i++)columns[i+offset]=history.get(i);
        return new Snapshot(state,elapsed,columns);
    }
    String encode(){
        StringBuilder out=new StringBuilder("v1");
        for(Run r:history){
            out.append(';').append(r.number).append(',').append(r.duration);
            for(int i=0;i<TARGETS.length;i++)out.append(',').append(r.split(i));
        }
        return out.toString();
    }
    private void restore(String saved){
        if(saved==null||saved.length()>2048)return;
        String[] records=saved.split(";",-1);
        if(records.length<1||!"v1".equals(records[0])||records.length>HISTORY+1)return;
        List<Run> decoded=new ArrayList<>();
        try{
            for(int i=1;i<records.length;i++){
                String[] fields=records[i].split(",",-1);
                if(fields.length!=2+TARGETS.length)return;
                int num=Integer.parseInt(fields[0]);long duration=Long.parseLong(fields[1]);
                if(num<1||num>99||duration<0)return;
                if(!decoded.isEmpty()&&num%99+1!=decoded.get(decoded.size()-1).number)return;
                long[] data=new long[TARGETS.length];long prior=-1;boolean missing=false;
                for(int j=0;j<data.length;j++){
                    long split=Long.parseLong(fields[j+2]);
                    if(split<-1||split>duration||(split>=0&&(missing||split<prior)))return;
                    if(split<0)missing=true;else prior=split;
                    data[j]=split;
                }
                decoded.add(new Run(num,duration,data));
            }
            history.addAll(decoded);
        }catch(NumberFormatException ignored){}
    }
    static String seconds(long ms){return ms<0?"—":String.format(Locale.US,"%.2f",ms/1000.0);}
    static String runLabel(int number){return String.format(Locale.US,"#%02d",number);}
}
