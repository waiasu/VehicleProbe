package jp.waiasu.vehicleprobe;

import java.io.ByteArrayOutputStream;
import java.util.*;

/** One bounded DDT request to start or stop periodic telemetry. */
final class RecordTransfer {
    interface ReadResult { void received(byte[] value); }
    interface Host {
        void read(UUID uuid, String label, ReadResult result);
        void write(UUID uuid, byte[] bytes, String label, Runnable complete);
        void event(String text);
        void complete();
        void fail(String text);
    }
    private enum Step { NEW, CHECK_IDLE, CONTROL, WAIT_ACTIVE, DATA, CHECK_ACTIVE, WAIT_IDLE, DONE }
    private final Host host;
    private final byte[] payload;
    private final int id, maxChunk;
    private Step step=Step.NEW;
    private int offset, chunk;
    private boolean active, idle;
    RecordTransfer(Host host,int id,int mtu,int server,List<Integer> ids,int interval){
        this.host=host;this.id=id;this.maxChunk=Math.max(16,Math.min(493,mtu-7));
        this.payload=makeRequest(server,ids,interval);
    }
    static byte[] makeRequest(int server,List<Integer> ids,int interval){
        if(server<0||server>65535||ids.isEmpty()||ids.size()>64||(interval!=0&&interval!=1000&&interval!=500&&interval!=100))throw new IllegalArgumentException();
        ByteArrayOutputStream packed=new ByteArrayOutputStream();
        for(int id:ids){if(id<0||id>65535)throw new IllegalArgumentException();var(packed,id);}
        ByteArrayOutputStream body=new ByteArrayOutputStream();
        body.write(24);var(body,server);body.write(34);var(body,packed.size());
        byte[] p=packed.toByteArray();body.write(p,0,p.length);
        if(interval>0){body.write(48);var(body,interval);}
        byte[] b=body.toByteArray(),frame=new byte[b.length+5];
        frame[0]=1;frame[1]=0x10;frame[2]=(byte)(b.length>>16);frame[3]=(byte)(b.length>>8);frame[4]=(byte)b.length;
        System.arraycopy(b,0,frame,5,b.length);return frame;
    }
    static void var(ByteArrayOutputStream out,int n){while((n&~127)!=0){out.write((n&127)|128);n>>>=7;}out.write(n);}
    void start(){
        if(step!=Step.NEW)return;
        step=Step.CHECK_IDLE;host.read(LinkCardAuth.STATUS,"RECORD_DDT_IDLE",this::statusRead);
    }
    boolean finished(){return step==Step.DONE;}
    private void statusRead(byte[] s){
        if(step==Step.DONE)return;
        if(s.length<2){fail("invalid status");return;}
        int flag=s[0]&255, sid=s[1]&255;
        if(step==Step.CHECK_IDLE){
            if(flag!=0){fail("channel busy");return;}
            step=Step.CONTROL;
            byte[] ctrl={(byte)id,(byte)(payload.length>>16),(byte)(payload.length>>8),(byte)payload.length};
            host.write(LinkCardAuth.CONTROL,ctrl,"RECORD_DDT_START id="+id+" bytes="+payload.length,()->{
                if(step!=Step.CONTROL)return;
                if(active)sendChunk();else step=Step.WAIT_ACTIVE;
            });
        }else if(step==Step.CHECK_ACTIVE){if(flag==1&&sid==id)sendChunk();else fail("transfer not active");}
    }
    void notifyStatus(byte[] s){
        if(s.length<2||step==Step.DONE)return;
        int flag=s[0]&255,sid=s[1]&255;
        if(flag==1&&sid==id&&(step==Step.CONTROL||step==Step.WAIT_ACTIVE)){
            active=true;if(step==Step.WAIT_ACTIVE)sendChunk();
        }else if(flag==0&&sid==0&&(step==Step.WAIT_IDLE||(step==Step.DATA&&offset+chunk>=payload.length))){
            idle=true;if(step==Step.WAIT_IDLE)done();
        }
    }
    private void sendChunk(){
        chunk=Math.min(maxChunk,payload.length-offset);
        if(chunk<=0){fail("invalid chunk");return;}
        byte[] data=new byte[chunk+4];
        data[0]=(byte)id;data[1]=(byte)(offset>>16);data[2]=(byte)(offset>>8);data[3]=(byte)offset;
        System.arraycopy(payload,offset,data,4,chunk);step=Step.DATA;
        host.write(LinkCardAuth.DATA,data,"RECORD_DDT_DATA offset="+offset+" bytes="+chunk,()->{
            if(step!=Step.DATA)return;offset+=chunk;
            if(offset>=payload.length){step=Step.WAIT_IDLE;if(idle)done();}
            else{step=Step.CHECK_ACTIVE;host.read(LinkCardAuth.STATUS,"RECORD_DDT_ACTIVE",this::statusRead);}
        });
    }
    private void done(){step=Step.DONE;host.event("RECORD_REQUEST_SENT");host.complete();}
    private void fail(String reason){step=Step.DONE;host.fail(reason);}
}
