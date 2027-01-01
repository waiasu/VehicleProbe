package jp.waiasu.vehicleprobe;

import java.util.Arrays;
import java.util.UUID;

/** State machine for a single, normal LinkCard authentication attempt.
 * One GATT operation at a time; notifications may precede write callbacks.
 * Credential bytes are never formatted for logging.
 */
final class LinkCardAuth {
    static final UUID SERVICE=UUID.fromString("afa2cdf4-eccf-46a7-a5ea-9da428c0157a");
    static final UUID COMMAND=UUID.fromString("b606c7f9-e5a1-4e75-b313-2a920054a8eb");
    static final UUID RESPONSE=UUID.fromString("9c810d26-b605-4306-8c1c-755a1ba3066c");
    static final UUID STATUS=UUID.fromString("75ab2788-87f6-4f61-ba9c-6f85a12600d1");
    static final UUID CONTROL=UUID.fromString("56851826-a090-4f6a-a5df-d1776520f74a");
    static final UUID DATA=UUID.fromString("e998aeab-ea8f-4063-83aa-2017c1a44484");
    private static final int TRANSFER_ID=2;
    interface Host {
        boolean read(UUID characteristic);
        // Host must copy values retained beyond this method.
        boolean write(UUID characteristic,byte[] bytes);
        void event(String message);
        void finished(boolean ok,String message);
    }
    enum Step { NEW, APP_ID, CHECK_IDLE, REQUEST, WAIT_ACTIVE, DATA_WRITE, CHECK_ACTIVE, WAIT_IDLE, WAIT_RESULT, DONE }
    private final Host host;
    private final byte[] payload;
    private final int maxChunk;
    private Step step=Step.NEW;
    private boolean activeSeen, idleSeen, transferDone;
    private Boolean response;
    private int offset,chunk;
    LinkCardAuth(Host host,byte[] sessionProof,int mtu) {
        if(sessionProof.length!=20)throw new IllegalArgumentException("Invalid connection information length");
        this.host=host;
        this.payload=new byte[22];
        payload[0]=1;payload[1]=1;
        System.arraycopy(sessionProof,0,payload,2,20);
        maxChunk=Math.max(16,Math.min(493,mtu-7));
    }
    String stage(){return step.name();}
    void start(){
        if(step!=Step.NEW)return;
        step=Step.APP_ID;
        host.event("ConnectAppId TX / awaiting GATT write result");
        write(COMMAND,new byte[]{0,2,1,0,0,0x12,0x34});
    }
    void onWrite(UUID uuid,int status){
        if(step==Step.DONE)return;
        if(step==Step.APP_ID&&COMMAND.equals(uuid)){
            if(status!=0){fail("ConnectAppId write status="+status);return;}
            host.event("ConnectAppId GATT write OK");
            step=Step.CHECK_IDLE;
            readStatus();
        } else if(step==Step.REQUEST&&CONTROL.equals(uuid)){
            if(status!=0){fail("DDT control write status="+status);return;}
            host.event("DDT request GATT write OK");
            if(activeSeen)sendChunk();
            else step=Step.WAIT_ACTIVE;
        } else if(step==Step.DATA_WRITE&&DATA.equals(uuid)){
            if(status!=0){fail("DDT data write status="+status);return;}
            offset+=chunk;
            host.event("DDT data write OK / "+offset+"/"+payload.length+" bytes");
            if(offset>=payload.length){
                // The Android write callback has completed; the authentication material is no longer needed.
                Arrays.fill(payload,(byte)0);
                step=Step.WAIT_IDLE;
                if(idleSeen)completeTransfer();
            }else{
                step=Step.CHECK_ACTIVE;
                readStatus();
            }
        }
    }
    void onRead(UUID uuid,byte[] value,int status){
        if(!STATUS.equals(uuid)||(step!=Step.CHECK_IDLE&&step!=Step.CHECK_ACTIVE))return;
        if(status!=0||value.length<2){fail("DDT status read failed / status="+status+" len="+value.length);return;}
        int flag=value[0]&255, id=value[1]&255;
        host.event("DDT status read / flag="+flag+" id="+id);
        if(step==Step.CHECK_IDLE){
            if(flag!=0){fail("DDT channel is not idle");return;}
            step=Step.REQUEST;
            host.event("DDT request TX / transfer="+TRANSFER_ID+" len="+payload.length);
            write(CONTROL,new byte[]{(byte)TRANSFER_ID,0,0,(byte)payload.length});
        } else {
            if(flag!=1||id!=TRANSFER_ID){fail("DDT transfer no longer active");return;}
            sendChunk();
        }
    }
    void onNotify(UUID uuid,byte[] value){
        if(step==Step.DONE)return;
        if(STATUS.equals(uuid)&&value.length>=2){
            int flag=value[0]&255, id=value[1]&255;
            host.event("DDT status notification / flag="+flag+" id="+id);
            if(flag==1&&id==TRANSFER_ID&&(step==Step.REQUEST||step==Step.WAIT_ACTIVE)){
                activeSeen=true;
                if(step==Step.WAIT_ACTIVE)sendChunk();
            } else if(flag==0&&id==0&&(step==Step.WAIT_IDLE||
                (step==Step.DATA_WRITE&&offset+chunk>=payload.length))){
                idleSeen=true;
                if(step==Step.WAIT_IDLE)completeTransfer();
            }
        } else if(RESPONSE.equals(uuid)&&value.length>=2&&value[0]==1&&value[1]==2) {
            if(value.length!=3){fail("Invalid authentication response length");return;}
            // A response is meaningful only after the authentication transfer actually started.
            if(step!=Step.DATA_WRITE&&step!=Step.WAIT_IDLE&&step!=Step.WAIT_RESULT)return;
            response=(value[2]==1);
            host.event("AuthenticationV2Response / accepted="+response);
            if(!response){fail("Vehicle rejected authentication");return;}
            if(transferDone)done(true,"AuthenticationV2 accepted");
        }
    }
    private void sendChunk(){
        chunk=Math.min(maxChunk,payload.length-offset);
        if(chunk<=0){fail("DDT chunk length invalid");return;}
        byte[] packet=new byte[4+chunk];
        packet[0]=(byte)TRANSFER_ID;
        packet[1]=(byte)(offset>>16);packet[2]=(byte)(offset>>8);packet[3]=(byte)offset;
        System.arraycopy(payload,offset,packet,4,chunk);
        step=Step.DATA_WRITE;
        host.event("Authentication transfer TX / offset="+offset+" length="+chunk+" (payload redacted)");
        write(DATA,packet);
    }
    private void completeTransfer(){
        transferDone=true;
        step=Step.WAIT_RESULT;
        host.event("DDT transfer complete");
        if(Boolean.TRUE.equals(response))done(true,"AuthenticationV2 accepted");
    }
    private void readStatus(){if(!host.read(STATUS))fail("DDT status read not started");}
    private void write(UUID uuid,byte[] bytes){
        try{if(!host.write(uuid,bytes))fail("GATT write not started at "+step);}
        finally{Arrays.fill(bytes,(byte)0);}
    }
    void timeout(){if(step!=Step.DONE)fail("Authentication timeout at "+step);}
    void cancel(){step=Step.DONE;Arrays.fill(payload,(byte)0);}
    private void fail(String reason){done(false,reason);}
    private void done(boolean ok,String reason){
        if(step==Step.DONE)return;
        step=Step.DONE;Arrays.fill(payload,(byte)0);
        host.finished(ok,reason);
    }
}
