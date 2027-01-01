package jp.waiasu.vehicleprobe;

import java.io.*;
import java.util.*;
public final class MonitorFlowTest {
    static void check(boolean yes,String reason){if(!yes)throw new AssertionError(reason);}
    static class Fake extends ProtocolFixture.Fake{
        final Map<Integer,byte[]> samples=new HashMap<>();
        int paired=0;byte[] frame1,frame72;
        @Override public void monitorFrame(byte[] a,byte[] b){paired++;frame1=a;frame72=b;}
        @Override public void recordReceived(int id,byte[] raw){samples.put(id,raw);}
    }
    static Fake setup(VehicleDiscovery[] out){
        Fake f=new Fake();VehicleDiscovery d=new VehicleDiscovery(f);out[0]=d;
        d.start();f.done();
        d.onNotify(LinkCardAuth.RESPONSE,ProtocolFixture.frame(0x104,new byte[]{24,(byte)0xe0,9}));f.done();
        d.onNotify(LinkCardAuth.RESPONSE,ProtocolFixture.frame(0x127,new byte[]{24,(byte)0xe0,9,34,4,1,3,9,72}));
        check(d.discoveryComplete()&&d.supportsMonitor(),"automatic discovery complete");return f;
    }
    static void transfer(Fake f,VehicleDiscovery d,int id,byte[] exact){
        check(f.uuid.equals(LinkCardAuth.STATUS),"read status");f.read((byte)0,(byte)0);
        f.done();d.onNotify(LinkCardAuth.STATUS,new byte[]{1,(byte)id});
        check(f.uuid.equals(LinkCardAuth.DATA)&&Arrays.equals(f.data,exact),"exact request "+RecordValues.hex(f.data));
        f.done();d.onNotify(LinkCardAuth.STATUS,new byte[]{0,0});
    }
    static void data(VehicleDiscovery d){
        ByteArrayOutputStream body=new ByteArrayOutputStream();
        ProtocolFixture.append(body,new byte[]{24,(byte)0xe0,9});
        ProtocolFixture.record(body,1,ProtocolFixture.RAW);
        ProtocolFixture.record(body,3,new byte[]{1,2,3,4});
        ProtocolFixture.record(body,72,new byte[]{0,0,(byte)0xd2,(byte)0xb3});
        d.onNotify(LinkCardAuth.RESPONSE,ProtocolFixture.frame(0x10f,body.toByteArray()));
    }
    static byte[] request(int id,int ms){
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        byte[] header=ms==0?new byte[]{(byte)id,0,0,0,1,16,0,0,7,24,(byte)0xe0,9,34,2,1,72}
            :new byte[]{(byte)id,0,0,0,1,16,0,0,(byte)(ms==100?9:10),24,(byte)0xe0,9,34,2,1,72,48};
        ProtocolFixture.append(b,header);
        if(ms==100)b.write(100);
        else if(ms==500){b.write(0xf4);b.write(3);}
        else if(ms==1000){b.write(0xe8);b.write(7);}
        return b.toByteArray();
    }
    public static void main(String[] args){
        VehicleDiscovery[] out=new VehicleDiscovery[1];Fake f=setup(out);VehicleDiscovery d=out[0];
        int transferId=3;
        for(int ms:new int[]{1000,500,100}){
            f.samples.clear();f.paired=0;d.startMonitor(183,ms);
            transfer(f,d,transferId++,request(transferId-1,ms));
            check(d.liveCanStop()&&d.liveInterval()==ms,"live start "+ms);
            data(d);f.time+=ms;data(d);
            check(f.samples.keySet().equals(new HashSet<>(Arrays.asList(1,72))),"only ID1+72");
            check(d.liveStatus().contains("2 回"),"frames");
            check(f.paired==2&&Arrays.equals(f.frame1,ProtocolFixture.RAW)&&f.frame72.length==4,"one paired sample per message");
            ByteArrayOutputStream single=new ByteArrayOutputStream();ProtocolFixture.append(single,new byte[]{24,(byte)0xe0,9});ProtocolFixture.record(single,1,ProtocolFixture.RAW);
            d.onNotify(LinkCardAuth.RESPONSE,ProtocolFixture.frame(0x10f,single.toByteArray()));
            check(f.paired==3&&f.frame72==null,"missing ID72 never reused");
            check(MonitorValues.value(0,f.samples.get(1),null).equals("1626"),"rpm");
            check(MonitorValues.value(ODO(),null,f.samples.get(72)).equals("5393.9"),"odo");
            d.stopLive();data(d);check(f.paired==3,"no recording during stop");transfer(f,d,transferId++,request(transferId-1,0));
            f.time+=3000;d.tick();check(!d.liveActive()&&!d.busy()&&f.fatal==null,"stop confirmed");
        }
        byte[] raw=ProtocolFixture.RAW.clone();raw[22]=112;raw[29]=(byte)128;raw[30]=120;raw[26]=4;
        check(MonitorValues.LABELS.length==19,"19 fields");
        check(MonitorValues.value(2,raw,null).equals("4.0"),"ms");
        check(MonitorValues.value(4,raw,null).equals("29.5"),"ISC");
        check(MonitorValues.value(13,raw,null).equals("-6.25"),"total trim");
        check(MonitorValues.value(16,raw,null).equals("+0.00"),"STFT");
        check(MonitorValues.value(17,raw,null).equals("-6.25"),"LTFT");
        check(MonitorValues.value(14,raw,null).equals("OL-Drive (4)"),"fuel state");
        for(int i=0;i<18;i++)check(!MonitorValues.value(i,raw,null).equals("—"),"field "+i);
        check(MonitorValues.value(0,new byte[3],null).equals("—"),"short frame ignored");
        ReceiveStats stats=new ReceiveStats();stats.reset(100);stats.add(1000,raw);stats.add(1100,raw);stats.add(1300,raw);
        check(stats.summary().contains("150.0 ms")&&stats.summary().contains("同一値 2")&&stats.summary().contains("推定欠落 1"),"arrival stats");
        boolean rejected=false;try{RecordTransfer.makeRequest(1248,Arrays.asList(1,72),10);}catch(IllegalArgumentException e){rejected=true;}
        check(rejected,"invalid interval rejected");
        System.out.println("MonitorFlowTest PASS");
    }
    static int ODO(){return MonitorValues.ODO;}
}
