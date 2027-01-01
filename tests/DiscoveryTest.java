package jp.waiasu.vehicleprobe;
import java.util.*;
public final class DiscoveryTest {
    private static void check(boolean b){if(!b)throw new AssertionError();}
    private static final class Fake implements VehicleDiscovery.Host {
        UUID uuid;byte[] data;Runnable done;long time=100;String fatal;
        List<String> events=new ArrayList<>();
        @Override public void send(UUID u,byte[] b,String label,Runnable c){uuid=u;data=b.clone();done=c;events.add(label);}
        @Override public void read(UUID uuid,String label,RecordTransfer.ReadResult callback){throw new AssertionError("unexpected read");}
        @Override public void event(String text){events.add(text);}
        @Override public void changed(){}
        @Override public long now(){return time;}
        @Override public void fatal(String str){fatal=str;}
        void expect(UUID u,byte... bytes){check(u.equals(uuid)&&Arrays.equals(data,bytes));}
        void complete(){Runnable c=done;done=null;if(c!=null)c.run();}
    }
    public static void main(String[] args){
        Fake f=new Fake(); VehicleDiscovery d=new VehicleDiscovery(f);
        d.onNotify(LinkCardAuth.RESPONSE,new byte[]{1,0x35,42});
        f.expect(LinkCardAuth.COMMAND,(byte)1,(byte)0x36,(byte)42);
        check(d.aliveCount()==0);f.complete();check(d.aliveCount()==1);
        d.start();f.expect(LinkCardAuth.COMMAND,(byte)1,(byte)3);f.complete();
        // Server list with one unpacked and one packed ID.
        byte[] resp={1,4,0,0,0,24,7,26,1,9};
        d.onNotify(VehicleDiscovery.RX_START,new byte[]{2,0,0,(byte)resp.length});
        f.expect(VehicleDiscovery.RX_STATUS,(byte)1,(byte)2);
        d.onNotify(VehicleDiscovery.RX_DATA,new byte[]{2,0,0,0,1,4,0,0,0,24});
        f.expect(VehicleDiscovery.RX_DATA,(byte)2);
        d.onNotify(VehicleDiscovery.RX_DATA,new byte[]{2,0,0,6,7,26,1,9});
        f.expect(VehicleDiscovery.RX_STATUS,(byte)0,(byte)0);f.complete();
        f.expect(LinkCardAuth.COMMAND,(byte)1,(byte)0x26,(byte)0,(byte)7);f.complete();
        // Support IDs via one DDTv2 fragment, including multi-byte varint.
        d.onNotify(VehicleDiscovery.RX_V2,new byte[]{0,1,1,1,1,0x27,0,0,0,24,7,34,3,10,(byte)0x82,1});
        f.expect(LinkCardAuth.COMMAND,(byte)1,(byte)0x26,(byte)0,(byte)9);f.complete();
        d.onNotify(LinkCardAuth.RESPONSE,new byte[]{1,0x27,0,0,0,24,9,32,3});
        check(!d.busy()&&d.summary().contains("完了")&&d.summary().contains("130")&&d.summary().contains("9: 1"));
        check(f.fatal==null);
        d.start();f.time+=16000;d.tick();check(!d.busy()&&d.summary().contains("タイムアウト"));
        d.onNotify(VehicleDiscovery.RX_START,new byte[]{1,0x7f,0,0});check(f.fatal!=null);
        System.out.println("DiscoveryTest PASS");
    }
}
