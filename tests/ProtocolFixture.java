package jp.waiasu.vehicleprobe;
import java.io.ByteArrayOutputStream;
import java.util.*;
final class ProtocolFixture {
    static final byte[] RAW=new byte[]{6,90,0,8,35,59,(byte)195,33,0,0,0,42,0,30,43,38,106,0,(byte)204,(byte)128,(byte)128,0,112,0,0,0,1,72,0,(byte)128,120,(byte)128,(byte)128};
    static class Fake implements VehicleDiscovery.Host {
        UUID uuid;byte[] data;Runnable done;RecordTransfer.ReadResult read;long time=100;String fatal;
        final List<String> events=new ArrayList<>();
        @Override public void send(UUID u,byte[] b,String label,Runnable c){uuid=u;data=b;done=c;events.add(label);}
        @Override public void read(UUID u,String label,RecordTransfer.ReadResult r){uuid=u;read=r;events.add(label);}
        @Override public void event(String s){events.add(s);}
        @Override public void changed(){}
        @Override public long now(){return time;}
        @Override public void fatal(String s){fatal=s;}
        void done(){Runnable c=done;done=null;if(c!=null)c.run();}
        void read(byte... value){RecordTransfer.ReadResult r=read;read=null;r.received(value);}
    }
    static byte[] frame(int cmd,byte[] body){
        byte[] bytes=new byte[body.length+5];bytes[0]=(byte)(cmd>>8);bytes[1]=(byte)cmd;bytes[4]=(byte)body.length;
        System.arraycopy(body,0,bytes,5,body.length);return bytes;
    }
    static void append(ByteArrayOutputStream out,byte[] b){out.write(b,0,b.length);}
    static void record(ByteArrayOutputStream out,int id,byte[] raw){
        out.write(34);out.write(raw.length+4);out.write(8);out.write(id);out.write(18);out.write(raw.length);append(out,raw);
    }
}
