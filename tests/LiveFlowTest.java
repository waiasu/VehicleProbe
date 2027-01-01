package jp.waiasu.vehicleprobe;
import java.io.ByteArrayOutputStream;
import java.util.*;
public final class LiveFlowTest {
    static void check(boolean b){if(!b)throw new AssertionError();}
    static ProtocolFixture.Fake setup(VehicleDiscovery[] out){
        ProtocolFixture.Fake f=new ProtocolFixture.Fake();
        VehicleDiscovery d=new VehicleDiscovery(f);out[0]=d;d.start();f.done();
        d.onNotify(LinkCardAuth.RESPONSE,ProtocolFixture.frame(0x104,new byte[]{24,(byte)0xe0,9}));f.done();
        d.onNotify(LinkCardAuth.RESPONSE,ProtocolFixture.frame(0x127,new byte[]{24,(byte)0xe0,9,34,4,1,3,9,72}));
        return f;
    }
    static void completeTransfer(ProtocolFixture.Fake f,VehicleDiscovery d,int id,boolean start){
        check(f.uuid.equals(LinkCardAuth.STATUS));f.read((byte)0,(byte)0);
        check(f.uuid.equals(LinkCardAuth.CONTROL));
        // Active status can precede the write callback.
        d.onNotify(LinkCardAuth.STATUS,new byte[]{1,(byte)id});f.done();
        check(f.uuid.equals(LinkCardAuth.DATA));
        byte[] expected=MonitorFlowTest.request(id,start?1000:0);
        check(Arrays.equals(f.data,expected));d.onNotify(LinkCardAuth.STATUS,new byte[]{0,0});f.done();
    }
    static void frame(VehicleDiscovery d,int rpm){
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        ProtocolFixture.append(b,new byte[]{24,(byte)0xe0,9});byte[] basic=new byte[33];basic[0]=(byte)(rpm>>8);basic[1]=(byte)rpm;
        ProtocolFixture.record(b,1,basic);ProtocolFixture.record(b,72,new byte[]{0,0,1,0});
        d.onNotify(LinkCardAuth.RESPONSE,ProtocolFixture.frame(0x10f,b.toByteArray()));
    }
    public static void main(String[] args){
        VehicleDiscovery[] out=new VehicleDiscovery[1];ProtocolFixture.Fake f=setup(out);VehicleDiscovery d=out[0];
        d.startMonitor(183,1000);check(d.liveActive()&&d.busy());completeTransfer(f,d,3,true);
        frame(d,1600);check(d.liveCanStop()&&f.events.stream().anyMatch(e->e.startsWith("RECORD_DATA")&&e.contains("hex=06 40 ")));
        f.time+=1000;frame(d,1900);check(f.events.stream().anyMatch(e->e.startsWith("RECORD_DATA")&&e.contains("hex=07 6C "))&&d.liveStatus().contains("2 回"));
        d.onNotify(LinkCardAuth.RESPONSE,new byte[]{1,0x35,8});f.done();check(d.aliveCount()==1);
        d.stopLive();completeTransfer(f,d,4,false);check(d.liveActive());
        // Last in-flight sample extends quiet confirmation.
        f.time+=1000;frame(d,2000);f.time+=2999;d.tick();check(d.liveActive());
        f.time+=1;d.tick();check(!d.liveActive()&&!d.busy()&&f.fatal==null);
        // Verify stop failure falls back to disconnect.
        f=setup(out);d=out[0];d.startMonitor(183,1000);completeTransfer(f,d,3,true);frame(d,1700);
        d.stopLive();completeTransfer(f,d,4,false);
        for(int i=0;i<7;i++){f.time+=1000;frame(d,1700);d.tick();}
        check(f.fatal!=null);
        // Verify missing live data triggers a zero-interval stop request.
        f=setup(out);d=out[0];d.startMonitor(183,1000);completeTransfer(f,d,3,true);
        f.time+=6001;d.tick();completeTransfer(f,d,4,false);f.time+=3000;d.tick();
        check(!d.liveActive()&&f.events.stream().anyMatch(e->e.startsWith("LIVE_STOP_REQUEST")&&e.contains("応答なし")));
        System.out.println("LiveFlowTest PASS");
    }
}
