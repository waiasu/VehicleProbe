package jp.waiasu.vehicleprobe;

import java.io.ByteArrayOutputStream;
import java.util.*;

final class VehicleDiscovery {
    static final UUID RX_START=UUID.fromString("77808451-e42f-4f6b-83ed-3ab44aa3d16a");
    static final UUID RX_STATUS=UUID.fromString("1a1a7a79-3d72-42a1-b084-843058453068");
    static final UUID RX_DATA=UUID.fromString("347456ee-a588-4dd5-bd98-62be3672e27a");
    static final UUID RX_V2=UUID.fromString("e974b9a1-fa31-43c6-91ae-09931f3f6ef1");
    static final UUID RX_V3=UUID.fromString("56dc2d58-cbe1-4ba9-a104-e9b8eb4da95c");
    private static final int MAX_BYTES=65536, MAX_SERVERS=64, MAX_IDS=4096;
    interface Host {
        void send(UUID uuid, byte[] bytes, String label, Runnable complete);
        void read(UUID uuid, String label, RecordTransfer.ReadResult result);
        void event(String text);
        void changed();
        long now();
        void fatal(String reason);
        default void recordReceived(int id,byte[] raw){}
        default void monitorFrame(byte[] id1,byte[] id72){}
    }
    private final Host host;
    private static final int RECORD_SERVER=1248;
    private static final List<Integer> RECORD_IDS=Arrays.asList(1,72);
    private final LinkedHashMap<Integer,byte[]> records=new LinkedHashMap<>();
    private final LinkedHashSet<Integer> wanted=new LinkedHashSet<>();
    private RecordTransfer recordTx;
    private enum Live { OFF, STARTING, RUNNING, STOPPING, QUIET }
    private Live live=Live.OFF;
    private long liveDeadline, quietSince, liveLast, liveFrames;
    private int liveMtu, liveInterval=1000;
    boolean liveActive(){return live!=Live.OFF;}
    boolean liveCanStop(){return live==Live.RUNNING;}
    String liveStatus(){
        if(live==Live.OFF)return liveFrames==0?"ライブ未開始":"停止中 / 受信 "+liveFrames+" 回";
        if(live==Live.STARTING)return "定期配信開始中…";
        if(live==Live.STOPPING||live==Live.QUIET)return "定期配信停止確認中…";
        return "ライブ / "+liveInterval+"ms間隔要求 / 受信 "+liveFrames+" 回"+(liveFrames==0?"":" / 最終 "+Math.max(0,(host.now()-liveLast)/1000)+" 秒前");
    }
    void startMonitor(int mtu,int interval){startLive(mtu,RECORD_IDS,interval);}
    int liveInterval(){return liveInterval;}
    boolean supportsMonitor(){return support.containsKey(RECORD_SERVER)&&support.get(RECORD_SERVER).containsAll(Arrays.asList(1,72));}
    boolean discoveryComplete(){return expected==-2&&result.equals("対応データ一覧取得完了");}
    private void startLive(int mtu,List<Integer> requested,int interval){
        if(interval!=100&&interval!=500&&interval!=1000)throw new IllegalArgumentException("interval");
        if(busy()||!selectRecords(requested))return;
        records.clear();liveFrames=0;
        liveMtu=mtu;liveInterval=interval;liveFrames=0;liveLast=0;
        live=Live.STARTING;
        liveDeadline=host.now()+10000;
        host.event("LIVE_START interval_ms="+interval+" server="+RECORD_SERVER+" ids="+wanted);
        sendRecordTransfer(mtu,interval,()->{
            if(live!=Live.STARTING)return;
            live=Live.RUNNING;liveDeadline=host.now()+6000;
            host.event("LIVE_START_SENT");host.changed();
        });
        host.changed();
    }
    void stopLive(){stopLive("");}
    private void stopLive(String reason){
        if(live!=Live.RUNNING)return;
        live=Live.STOPPING;
        liveDeadline=host.now()+10000;
        host.event("LIVE_STOP_REQUEST "+reason);
        sendRecordTransfer(liveMtu,0,()->{
            if(live!=Live.STOPPING)return;
            live=Live.QUIET;quietSince=host.now();liveDeadline=quietSince+6500;
            host.event("LIVE_STOP_SENT waiting_for_quiet");host.changed();
        });
        host.changed();
    }
    private void sendRecordTransfer(int mtu,int interval,Runnable completed){
        int id=++outboundId;if(id>127){outboundId=3;id=3;}
        recordTx=new RecordTransfer(new RecordTransfer.Host(){
            @Override public void read(UUID u,String label,RecordTransfer.ReadResult callback){host.read(u,label,callback);}
            @Override public void write(UUID u,byte[] data,String label,Runnable callback){host.send(u,data,label,callback);}
            @Override public void event(String text){host.event(text);}
            @Override public void complete(){completed.run();}
            @Override public void fail(String text){host.fatal("Record DDT: "+text);}
        },id,mtu,RECORD_SERVER,new ArrayList<>(wanted),interval);
        recordTx.start();
    }
    private void tickLive(long now){
        if(live==Live.OFF)return;
        if(live==Live.QUIET){
            if(now-quietSince>=3000&&buffer==null){
                live=Live.OFF;liveDeadline=0;
                host.event("LIVE_STOP_CONFIRMED frames="+liveFrames);host.changed();
                return;
            }
            if(now>=liveDeadline){host.event("LIVE_STOP_UNCONFIRMED; disconnecting");host.fatal("定期配信停止を確認できないため切断");}
        }else if(now>=liveDeadline){
            if(live==Live.RUNNING)stopLive("定期配信応答なし");
            else host.fatal("定期配信コマンドタイムアウト");
        }else if(live==Live.RUNNING)host.changed();
    }
    private int outboundId=2;
    private boolean selectRecords(List<Integer> requested){
        if(!support.containsKey(RECORD_SERVER))return false;
        wanted.clear();
        for(int id:requested)if(support.get(RECORD_SERVER).contains(id))wanted.add(id);
        return !wanted.isEmpty();
    }
    private void parseRecords(byte[] data){
        if(!liveActive())return;
        try{
            if(data.length<5||u24(data,2)!=data.length-5)throw new IllegalArgumentException();
            Integer server=new Proto(data,5,data.length).scalar(3);
            if(server==null||server!=RECORD_SERVER){host.event("RECORD_RESPONSE unexpected server="+server);return;}
            boolean found=false;
            byte[] frameId1=null,frameId72=null;
            for(byte[] nested:new Proto(data,5,data.length).bytes(4,64)){
                Integer id=new Proto(nested,0,nested.length).scalar(1);
                if(id==null||!wanted.contains(id))continue;
                List<byte[]> fields=new Proto(nested,0,nested.length).bytes(2,1);
                if(fields.isEmpty())continue;
                byte[] raw=fields.get(0);if(raw.length>4096)throw new IllegalArgumentException();
                records.put(id,raw);found=true;
                host.event("RECORD_DATA server="+server+" id="+id+" len="+raw.length+" hex="+RecordValues.hex(raw));
                host.recordReceived(id,raw.clone());
                if(id==1&&raw.length==33)frameId1=raw;
                if(id==72&&raw.length==4)frameId72=raw;
            }
            if(found&&liveActive()){
                if(live==Live.RUNNING&&(frameId1!=null||frameId72!=null))host.monitorFrame(frameId1,frameId72);
                liveFrames++;liveLast=host.now();
                if(live==Live.RUNNING){liveDeadline=liveLast+6000;}
                if(live==Live.QUIET)quietSince=liveLast;
                host.event("LIVE_FRAME "+liveFrames+" ids="+records.keySet());
            }
            host.changed();
        }catch(IllegalArgumentException e){
            host.event("RECORD_PARSE_ERROR bytes="+data.length);
            host.changed();
        }
    }
    private final ArrayDeque<Integer> remaining=new ArrayDeque<>();
    private final Map<Integer,List<Integer>> support=new LinkedHashMap<>();
    private List<Integer> servers=Collections.emptyList();
    private int expected=-2, alive=0, requestGeneration=0;
    private long deadline=0, transferDeadline=0;
    private String result="未取得";
    private byte[] buffer;
    private int transferId, received;
    private boolean finishing;
    private int v2Sequence=-1, v2Size;
    private byte[][] v2Parts;
    private long v2Deadline;
    VehicleDiscovery(Host host){this.host=host;}
    int aliveCount(){return alive;}
    boolean busy(){return expected!=-2||liveActive();}
    String summary(){
        StringBuilder s=new StringBuilder(result);
        if(!servers.isEmpty())s.append("\n車両側データ提供元: ").append(servers.size()).append("件 ").append(servers);
        for(Map.Entry<Integer,List<Integer>> e:support.entrySet()){
            s.append("\nID ").append(e.getKey()).append(": ").append(e.getValue().size()).append("項目");
            if(!e.getValue().isEmpty()){
                List<Integer> ids=e.getValue();
                s.append(" ").append(ids.subList(0,Math.min(24,ids.size())));
                if(ids.size()>24)s.append(" …");
            }
        }
        return s.toString();
    }
    void start(){
        if(busy())return;
        remaining.clear();support.clear();servers=Collections.emptyList();records.clear();wanted.clear();
        result="対応データを問い合わせ中…";
        expected=-1;request(new byte[]{1,3},"SERVER_LIST_REQUEST");host.changed();
    }
    private void request(byte[] data,String label){
        deadline=host.now()+15000;
        int generation=++requestGeneration;
        host.send(LinkCardAuth.COMMAND,data,label,()->{if(generation==requestGeneration&&busy())deadline=host.now()+15000;});
    }
    private void next(){
        if(remaining.isEmpty()){
            expected=-2;deadline=0;result="対応データ一覧取得完了";
            host.event("DISCOVERY_COMPLETE servers="+servers.size()+" lists="+support.size());
        } else {
            expected=remaining.removeFirst();
            request(new byte[]{1,0x26,(byte)(expected>>8),(byte)expected},"SUPPORT_IDS_REQUEST server="+expected);
        }
        host.changed();
    }
    private void queryError(String reason){
        if(expected!=-2){expected=-2;deadline=0;remaining.clear();requestGeneration++;result="取得中断: "+reason;host.event("DISCOVERY_STOP "+reason);host.changed();}
    }
    void tick(){
        long now=host.now();
        tickLive(now);
        if(deadline>0&&now>=deadline)queryError("応答タイムアウト");
        if(transferDeadline>0&&now>=transferDeadline){host.fatal("DDT receive timeout");return;}
        if(v2Parts!=null&&now>=v2Deadline){v2Parts=null;host.event("DDT_V2 timeout");}
    }
    boolean onNotify(UUID uuid,byte[] v){
        if(LinkCardAuth.STATUS.equals(uuid)&&liveActive()&&recordTx!=null&&!recordTx.finished()){
            recordTx.notifyStatus(v);return true;
        }
        if(LinkCardAuth.RESPONSE.equals(uuid)&&v.length>=2){
            int cmd=u16(v,0);
            if(cmd==0x135&&v.length==3){
                final int id=v[2]&255;
                host.event("ALIVE RX id="+id);
                host.send(LinkCardAuth.COMMAND,new byte[]{1,0x36,v[2]},"ALIVE_RESPONSE id="+id,()->{alive++;host.event("ALIVE_OK count="+alive);host.changed();});
                return true;
            }
            // Some firmware returns the same supported-list message on the command channel.
            if(cmd==0x104||cmd==0x127||cmd==0x10f){parse(v);return true;}
        }
        if(RX_START.equals(uuid)){startTransfer(v);return true;}
        if(RX_DATA.equals(uuid)){chunk(v);return true;}
        if(RX_V2.equals(uuid)){v2(v);return true;}
        return RX_V3.equals(uuid); // not decoded in this build
    }
    private void startTransfer(byte[] v){
        if(v.length<4){host.event("DDT invalid control length="+v.length);return;}
        int len=u24(v,1);
        if(len<2||len>MAX_BYTES){host.fatal("DDT invalid size="+len);return;}
        if(buffer!=null){host.fatal("DDT overlapping transfer");return;}
        transferId=v[0]&255;buffer=new byte[len];received=0;finishing=false;transferDeadline=host.now()+10000;
        host.event("DDT_START id="+transferId+" bytes="+len);
        host.send(RX_STATUS,new byte[]{1,v[0]},"DDT_ACTIVE_ON",null);
    }
    private void chunk(byte[] v){
        if(buffer==null){host.event("DDT unexpected data");return;}
        if(finishing||v.length<=4||(v[0]&255)!=transferId||u24(v,1)!=received||v.length-4>buffer.length-received){
            host.fatal("DDT invalid fragment");return;
        }
        System.arraycopy(v,4,buffer,received,v.length-4);received+=v.length-4;transferDeadline=host.now()+10000;
        if(received==buffer.length){
            finishing=true;
            host.send(RX_STATUS,new byte[]{0,0},"DDT_ACTIVE_OFF",()->{
                byte[] complete=buffer;buffer=null;finishing=false;transferDeadline=0;
                if(complete!=null){host.event("DDT_COMPLETE bytes="+complete.length);parse(complete);Arrays.fill(complete,(byte)0);}
            });
        } else host.send(RX_DATA,new byte[]{(byte)transferId},"DDT_FRAGMENT_ACK "+received+"/"+buffer.length,null);
    }
    private void v2(byte[] v){
        if(v.length<4)return;
        int seq=u16(v,0), part=v[2]&255,total=v[3]&255;
        if(part<1||total<part||total>127)return;
        if(v2Parts==null||v2Sequence!=seq){
            v2Parts=new byte[total][];v2Sequence=seq;v2Size=0;
        }
        if(v2Parts.length!=total){v2Parts=null;return;}
        if(v2Parts[part-1]==null){v2Size+=v.length-4;v2Parts[part-1]=Arrays.copyOfRange(v,4,v.length);}
        if(v2Size>MAX_BYTES){v2Parts=null;return;}
        v2Deadline=host.now()+10000;
        for(byte[] b:v2Parts)if(b==null)return;
        ByteArrayOutputStream out=new ByteArrayOutputStream(v2Size);
        for(byte[] b:v2Parts)out.write(b,0,b.length);
        v2Parts=null;byte[] data=out.toByteArray();host.event("DDT_V2_COMPLETE bytes="+data.length);parse(data);Arrays.fill(data,(byte)0);
    }
    private void parse(byte[] data){
        if(data.length<2)return;
        int cmd=u16(data,0);
        host.event(String.format(Locale.US,"DDT_MESSAGE cmd=0x%04X bytes=%d",cmd,data.length));
        if(cmd==0x10f){if(live==Live.QUIET)quietSince=host.now();parseRecords(data);return;}
        if(expected==-2||!(cmd==0x104||cmd==0x127))return;
        try{
            if(data.length<5)throw new IllegalArgumentException();
            Proto p=new Proto(data,5,data.length);
            if(cmd==0x104&&expected==-1){
                List<Integer> found=p.list(3,MAX_SERVERS);
                servers=new ArrayList<>(new LinkedHashSet<>(found));
                for(int id:servers){if(id<0||id>65535)throw new IllegalArgumentException();}
                host.event("SERVER_LIST "+servers);
                remaining.addAll(servers);next();
            }else if(cmd==0x127&&expected>=0){
                List<Integer> ids=p.list(4,MAX_IDS);
                Integer server=new Proto(data,5,data.length).scalar(3);
                // A default-valued protobuf scalar can be absent on the wire.
                int id=server==null?0:server;
                if(id!=expected){host.event("SUPPORT_IDS unexpected server="+id+" expected="+expected);return;}
                support.put(id,new ArrayList<>(new LinkedHashSet<>(ids)));
                host.event("SUPPORT_IDS server="+id+" count="+ids.size()+" ids="+ids);
                next();
            }
        }catch(IllegalArgumentException e){queryError("応答形式を解析できません");}
    }
    static int u16(byte[] v,int o){return (v[o]&255)*256+(v[o+1]&255);}
    static int u24(byte[] v,int o){return (v[o]&255)*65536+(v[o+1]&255)*256+(v[o+2]&255);}
    // Only the known numeric discovery fields are decoded; unknown fields are skipped.
    static final class Proto {
        final byte[] b;int i;final int end;
        Proto(byte[] b,int i,int end){this.b=b;this.i=i;this.end=end;}
        long var(){
            long n=0;for(int j=0;j<10;j++){
                if(i>=end)throw new IllegalArgumentException();
                int x=b[i++]&255;if(j==9&&(x&254)!=0)throw new IllegalArgumentException();
                n|=(long)(x&127)<<(j*7);if((x&128)==0)return n;
            }throw new IllegalArgumentException();
        }
        int size(){long n=var();if(n<0||n>end-i)throw new IllegalArgumentException();return (int)n;}
        void skip(int type){
            int n;switch(type){case 0:var();return;case 1:n=8;break;case 2:n=size();break;case 5:n=4;break;default:throw new IllegalArgumentException();}
            if(n>end-i)throw new IllegalArgumentException();i+=n;
        }
        List<Integer> list(int field,int max){
            List<Integer> out=new ArrayList<>();
            while(i<end){
                long tag=var();if(tag==0)throw new IllegalArgumentException();int type=(int)(tag&7);
                if(tag>>>3==field){
                    if(type==0)add(out,var(),max);
                    else if(type==2){int n=size(),limit=i+n;Proto part=new Proto(b,i,limit);while(part.i<limit)add(out,part.var(),max);i=limit;}
                    else throw new IllegalArgumentException();
                }else skip(type);
            }return out;
        }
        List<byte[]> bytes(int field,int max){
            List<byte[]> out=new ArrayList<>();
            while(i<end){
                long tag=var();if(tag==0)throw new IllegalArgumentException();int type=(int)(tag&7);
                if(tag>>>3==field&&type==2){
                    int n=size();if(out.size()>=max)throw new IllegalArgumentException();
                    out.add(Arrays.copyOfRange(b,i,i+n));i+=n;
                }else skip(type);
            }return out;
        }
        Integer scalar(int field){Integer value=null;while(i<end){long tag=var();if(tag==0)throw new IllegalArgumentException();if(tag>>>3==field&&(tag&7)==0)value=(int)var();else skip((int)(tag&7));}return value;}
        static void add(List<Integer> out,long n,int max){if(out.size()>=max||n<0||n>0xffffffffL)throw new IllegalArgumentException();out.add((int)n);}
    }
}
