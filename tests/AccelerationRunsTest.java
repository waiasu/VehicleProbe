package jp.waiasu.vehicleprobe;

public final class AccelerationRunsTest {
    private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static void eq(long expected,long actual){require(expected==actual,expected+" != "+actual);}
    private static void state(AccelerationRuns a,long t,AccelerationRuns.State state){
        require(a.snapshot(t).state==state,"expected "+state+", got "+a.snapshot(t).state);
    }
    private static void completedRun(AccelerationRuns a,long t){
        require(a.arm(0,t),"arm");
        require(!a.sample(t+100,10,100),"launch");
        require(!a.sample(t+200,30,100),"cross 20");
        require(!a.sample(t+300,28,100),"first drop");
        require(a.sample(t+400,27,100),"second drop");
    }
    public static void main(String[] args){
        AccelerationRuns a=new AccelerationRuns("");
        state(a,0,AccelerationRuns.State.IDLE);
        require(!a.sample(100,30,100),"do not start without button");
        require(a.arm(12,100),"arm while moving");
        state(a,100,AccelerationRuns.State.WAIT_ZERO);
        require(!a.arm(0,100),"repeat button cannot reset pending run");
        a.sample(200,15,100);
        state(a,200,AccelerationRuns.State.WAIT_ZERO);
        a.sample(300,0,100);
        state(a,300,AccelerationRuns.State.ARMED);
        a.sample(400,0,100);
        a.sample(500,10,100);
        a.sample(600,30,100);
        eq(150,a.snapshot(600).run(0).split(0));
        a.sample(700,54,100);
        eq(242,a.snapshot(700).run(0).split(1));
        a.sample(800,54,100); // flat speed does not stop
        a.sample(900,53,100); // one lower sample
        a.sample(1000,54,100); // recover and reset confirmation
        a.sample(1100,90,100); // crosses 60 & 80 on same sample
        eq(617,a.snapshot(1100).run(0).split(2));
        eq(672,a.snapshot(1100).run(0).split(3));
        a.sample(1200,110,100);
        eq(750,a.snapshot(1200).run(0).split(4));
        a.sample(1300,125,100);eq(867,a.snapshot(1300).run(0).split(5));
        require(!a.sample(1400,124,100),"first drop only");
        require(a.sample(1500,123,100),"second drop finishes");
        state(a,1500,AccelerationRuns.State.COMPLETE);
        eq(1000,a.snapshot(1600).elapsed);eq(1,a.snapshot(1600).run(0).number);
        String saved=a.encode();
        AccelerationRuns restored=new AccelerationRuns(saved);
        require(saved.equals(restored.encode()),"round trip");
        require(restored.snapshot(0).run(0).same(a.snapshot(1600).run(0)),"restored result");
        require(restored.arm(0,1700),"next arm");
        eq(2,restored.snapshot(1700).run(0).number);
        eq(1,restored.snapshot(1700).run(1).number);
        restored.sample(1800,5,100);
        restored.checkGap(2301,100);
        state(restored,2301,AccelerationRuns.State.INTERRUPTED);
        require(saved.equals(restored.encode()),"gap must not save partial run");
        require(restored.arm(0,2400),"arm after interruption");
        restored.sample(2500,Double.NaN,100);
        state(restored,2500,AccelerationRuns.State.INTERRUPTED);
        require(saved.equals(restored.encode()),"missing speed must not save partial run");
        for(int i=2;i<=99;i++)completedRun(restored,3000+i*1000L);
        eq(99,restored.snapshot(0).run(0).number);
        eq(95,restored.snapshot(0).run(4).number);
        AccelerationRuns wrap=new AccelerationRuns(restored.encode());
        completedRun(wrap,110000);
        eq(1,wrap.snapshot(0).run(0).number);
        eq(99,wrap.snapshot(0).run(1).number);
        eq(96,wrap.snapshot(0).run(4).number);
        require(wrap.encode().equals(new AccelerationRuns(wrap.encode()).encode()),"wrapped history round trip");
        require(wrap.arm(0,111000),"next");
        eq(2,wrap.snapshot(111000).run(0).number);
        require(wrap.encode().equals(new AccelerationRuns(wrap.encode()).encode()),"only completed runs persisted");
        require(new AccelerationRuns("broken").snapshot(0).run(0)==null,"bad storage safely ignored");
        System.out.println("AccelerationRunsTest passed");
    }
}
