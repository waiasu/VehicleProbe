package jp.waiasu.vehicleprobe;

import android.Manifest;
import android.app.*;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.*;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.function.Consumer;

/** Foreground connected-device service. All session state is serialized on the main looper.
 * RFCOMM blocks on its own thread; log writes/ZIPs run on a bounded single worker. */
@SuppressWarnings("deprecation")
public final class MonitorService extends Service {
    static final String START="jp.waiasu.vehicleprobe.START", STOP="jp.waiasu.vehicleprobe.STOP";
    static final String PREFS="vehicle-monitor", INTERVAL="interval", ADDRESS="vehicle-address", NAME="vehicle-name";
    private static final String CHANNEL="vehicle_monitor";
    private static final int NOTIFICATION_ID=73;
    private static final UUID CCCD=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final long CONNECT_MS=20000L, OP_MS=8000L, FIRST_SCAN_MS=6000L, RETRY_SCAN_MS=12000L;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Map<String,Device> devices=new LinkedHashMap<>();
    private final ArrayDeque<Op> operations=new ArrayDeque<>();
    private final Set<String> subscribed=new LinkedHashSet<>();
    private final ArrayDeque<ProtocolWrite> protocolQueue=new ArrayDeque<>();
    private final ArrayDeque<String> recent=new ArrayDeque<>();
    private BluetoothAdapter adapter;
    private BluetoothLeScanner scanner;
    private ScanCallback scan;
    private BluetoothGatt gatt;
    private SppProbe spp;
    private boolean sppConnected,bootstrapScan;
    private String expectedBleId;
    private Runnable sppTimeout,authTimeout;
    private byte[] sessionProof,authWriteBuffer,earlyTransfer,earlyAlive;
    private BluetoothGattCharacteristic authWriteCharacteristic;
    private LinkCardAuth auth;
    private VehicleDiscovery discovery;
    private ProtocolWrite protocolPending;
    private Runnable protocolTimeout,scanTimeout,connectionTimeout,operationTimeout;
    private Op pending;
    private boolean authPreparing,authMtuPending,authenticated,authFailed;
    private boolean connected,ready,opBlocked,destroyed,exporting;
    private Device selected;
    private int mtu=23;
    private long rxCount,rxBytes,begin;
    private String state="停止中",detail="";
    private SessionLog journal;
    private TelemetryRecorder telemetry;
    private AccelerationRuns acceleration;
    private static final String ACCEL_RUNS="acceleration-runs-v1";
    private boolean logBoundary=true;
    private final SimpleDateFormat dateClock=new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z",Locale.US);
    private final SimpleDateFormat clock=new SimpleDateFormat("HH:mm:ss.SSS",Locale.US);
    private boolean requested,stopping,choosing,foreground,tearingDown,uiVisible;
    private int failedAttempts;
    private boolean streamAttempted,changingInterval;
    private int interval=1000;
    private String rememberedAddress="",rememberedName="";
    private long retryAt,stopDeadline,streamStarted,streamId1At=-1,streamId72At=-1,lastStatsAt;
    private final ReceiveStats stats=new ReceiveStats();
    private byte[] lastId1,lastId72;
    private long lastId1At=-1,lastId72At=-1;
    private boolean rssiPending,rssiUnavailable;
    private long nextRssi,rssiTimeoutAt,lastRssiAt;
    private PowerManager.WakeLock wakeLock;
    private String notificationText="";
    private final IBinder binder=new LocalBinder();
    public final class LocalBinder extends Binder { MonitorService service(){return MonitorService.this;} }
    @Override public IBinder onBind(Intent i){return binder;}
    private long now(){return SystemClock.elapsedRealtime();}
    private SharedPreferences prefs(){return getSharedPreferences(PREFS,MODE_PRIVATE);}
    static int validateInterval(int v){return v==100||v==500||v==1000?v:1000;}
    private final BroadcastReceiver receiver=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){
            String a=i.getAction();
            if(BluetoothAdapter.ACTION_STATE_CHANGED.equals(a)){
                int v=i.getIntExtra(BluetoothAdapter.EXTRA_STATE,-1);
                log("BT","adapter state="+v);
                if(v==BluetoothAdapter.STATE_OFF||v==BluetoothAdapter.STATE_TURNING_OFF){
                    if(requested||stopping)failConnection("Bluetooth OFF");
                }else if(v==BluetoothAdapter.STATE_ON&&requested){retryAt=now();}
            }else if(BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(a)){
                BluetoothDevice b=i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if(b!=null&&permitted()){
                    int v=i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE,-1);
                    log("BOND",b.getAddress()+" state="+v);
                    Device d=devices.get(b.getAddress());if(d!=null)d.bonded=v==BluetoothDevice.BOND_BONDED;
                    if(requested&&v==BluetoothDevice.BOND_BONDED&&b.getAddress().equalsIgnoreCase(rememberedAddress))retryAt=now();
                }
            }
        }
    };
    @Override public void onCreate(){
        super.onCreate();begin=now();journal=new SessionLog(this);telemetry=TelemetryRecorder.get(this);
        BluetoothManager manager=(BluetoothManager)getSystemService(BLUETOOTH_SERVICE);
        adapter=manager==null?null:manager.getAdapter();
        interval=validateInterval(prefs().getInt(INTERVAL,1000));
        acceleration=new AccelerationRuns(prefs().getString(ACCEL_RUNS,""));
        rememberedAddress=prefs().getString(ADDRESS,"");rememberedName=prefs().getString(NAME,"");
        stats.reset(interval);
        IntentFilter f=new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(receiver,f,Context.RECEIVER_EXPORTED);else registerReceiver(receiver,f);
        log("APP","Vehicle Probe 0.11.1 / API "+Build.VERSION.SDK_INT+" / read-only monitor");
        log("APP","ID 1 + 72, authentication material redacted; corrections inferred; no vehicle settings writes");
        handler.post(tick);
    }
    @Override public int onStartCommand(Intent i,int flags,int startId){
        String action=i==null?null:i.getAction();
        if(STOP.equals(action)){stopMonitoring();return START_NOT_STICKY;}
        if(!START.equals(action)){if(!requested)stopSelf();return START_NOT_STICKY;}
        if(requested||stopping)return START_NOT_STICKY;
        if(!permitted()){state="Bluetooth権限が必要";stopSelf();return START_NOT_STICKY;}
        state="車両探索を準備中";
        try{
            startForeground(NOTIFICATION_ID,notification(state),ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            foreground=true;
            PowerManager pm=(PowerManager)getSystemService(POWER_SERVICE);
            if(pm!=null){wakeLock=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"VehicleProbe:monitor");wakeLock.setReferenceCounted(false);wakeLock.acquire();}
        }catch(Exception e){error("foreground start",e);state="常駐開始失敗";releaseForeground();stopSelf();return START_NOT_STICKY;}
        requested=true;choosing=false;detail="";failedAttempts=0;retryAt=now();log("MONITOR","START interval_ms="+interval);
        return START_NOT_STICKY;
    }
    private Notification notification(String text){
        NotificationManager nm=getSystemService(NotificationManager.class);
        if(nm!=null)nm.createNotificationChannel(new NotificationChannel(CHANNEL,"車両データ取得",NotificationManager.IMPORTANCE_LOW));
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class).setAction(MainActivity.OPEN_MONITOR),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,MonitorService.class).setAction(STOP),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Vehicle Probe").setContentText(text).setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_SERVICE)
            .addAction(new Notification.Action.Builder(null,"STOP",stop).build()).build();
    }
    private void updateNotification(){
        if(!foreground||state.equals(notificationText))return;
        notificationText=state;
        try{getSystemService(NotificationManager.class).notify(NOTIFICATION_ID,notification(state));}catch(Exception e){error("notification",e);}
        log("STATE",state+(detail.isEmpty()?"":" / "+detail));
    }
    private void releaseForeground(){
        if(wakeLock!=null){try{if(wakeLock.isHeld())wakeLock.release();}catch(Exception ignored){}wakeLock=null;}
        if(foreground){stopForeground(STOP_FOREGROUND_REMOVE);foreground=false;}
        notificationText="";
    }
    private final Runnable tick=new Runnable(){
        @Override public void run(){if(destroyed)return;try{advance();updateNotification();}catch(Exception e){error("monitor tick",e);failConnection("処理エラー");}if(!destroyed)handler.postDelayed(this,250);}
    };
    private void advance(){
        long t=now();
        acceleration.checkGap(t,interval);
        if(discovery!=null)discovery.tick();
        if(stopping){
            if(discovery==null||!discovery.liveActive()||t>=stopDeadline)finishStop();
            return;
        }
        if(!requested)return;
        if(!checkBT()){
            if(gatt!=null||spp!=null||scan!=null)disconnectResources("Bluetooth利用不可");
            state=permitted()?"Bluetooth ON待ち":"Bluetooth権限待ち";return;
        }
        if(choosing)return;
        if(gatt==null&&spp==null&&scan==null&&t>=retryAt){startScan(false);return;}
        if(discovery==null||!authenticated)return;
        if(rssiPending&&t>=rssiTimeoutAt){rssiPending=false;rssiUnavailable=true;log("RSSI","read timeout");pumpProtocol();}
        if(!discovery.busy()&&!discovery.liveActive()){
            if(!discovery.discoveryComplete()){failConnection("対応ID取得失敗");return;}
            if(!discovery.supportsMonitor()){failConnection("ID 1 または72に未対応");return;}
            if(streamAttempted&&!changingInterval){failConnection("配信停止・応答なし");return;}
            startStream(t);return;
        }
        if(discovery.liveCanStop()&&discovery.liveInterval()!=interval){
            acceleration.interrupt();changingInterval=true;state="取得周期変更中";log("INTERVAL","stop previous "+discovery.liveInterval()+" ms -> "+interval+" ms");discovery.stopLive();return;
        }
        if(discovery.liveCanStop()){
            if(streamStarted>0&&t-Math.max(streamStarted,streamId1At)>6500){failConnection("ID 1 応答なし");return;}
            if(t-lastStatsAt>=5000){lastStatsAt=t;log("STATS",stats.summary()+" / ID72 age_ms="+(streamId72At<0?-1:t-streamId72At));}
            if(!rssiUnavailable&&!rssiPending&&t>=nextRssi&&protocolPending==null&&protocolQueue.isEmpty()&&pending==null){
                nextRssi=t+5000;
                try{if(gatt.readRemoteRssi()){rssiPending=true;rssiTimeoutAt=t+2500;}}catch(Exception e){error("RSSI",e);}
            }
        }
    }
    private void startStream(long t){
        logBoundary=true;streamAttempted=true;changingInterval=false;streamStarted=t;streamId1At=streamId72At=-1;
        stats.reset(interval);lastStatsAt=t;nextRssi=t+2000;state="定期配信開始中";detail="";
        discovery.startMonitor(mtu,interval);
    }
    private void receiveTelemetry(int id,byte[] raw){
        long t=now();
        if(id==1){
            if(raw.length!=33){log("ERROR","unexpected ID1 len="+raw.length);return;}
            lastId1=raw;lastId1At=t;
            if(requested&&!changingInterval){
                streamId1At=t;stats.add(t,raw);failedAttempts=0;state="データ受信中";
                // This is an ID1 receipt, not a display frame or a periodic UI sample.
                if(acceleration.busy()&&acceleration.sample(t,MonitorValues.numeric(1,raw,null),interval)){
                    prefs().edit().putString(ACCEL_RUNS,acceleration.encode()).apply();
                }
            }
        }else if(id==72){
            if(raw.length!=4){log("ERROR","unexpected ID72 len="+raw.length);return;}
            lastId72=raw;lastId72At=t;if(requested&&!changingInterval)streamId72At=t;
        }
    }
    void stopMonitoring(){
        if(stopping)return;
        if(!requested){releaseForeground();stopSelf();return;}
        acceleration.interrupt();requested=false;choosing=false;stopping=true;state="停止処理中";detail="";stopDeadline=now()+5500;
        log("MONITOR","STOP "+stats.summary());stopScan("STOP");
        if(discovery!=null&&discovery.liveCanStop())discovery.stopLive();
        else finishStop();
    }
    private void finishStop(){
        requested=false;stopping=false;disconnectResources("STOP");state="停止中";detail="";
        log("MONITOR","STOPPED");releaseForeground();stopSelf();
    }
    private void failConnection(String reason){
        if(tearingDown||destroyed)return;
        log("SESSION_END",reason+" / "+stats.summary());
        disconnectResources(reason);
        if(stopping){finishStop();return;}
        if(requested){failedAttempts=Math.min(4,failedAttempts+1);long delay=6500L+(failedAttempts-1)*6000L;retryAt=now()+delay;state="車両再探索待ち";detail=reason;log("RETRY","delay_ms="+delay);}else{state="停止中";detail=reason;}
    }
    private void disconnectResources(String why){
        if(tearingDown)return;
        acceleration.interrupt();tearingDown=true;bootstrapScan=false;stopScan(why);
        closeGattResources(why);closeSppResources(why);
        streamAttempted=false;changingInterval=false;streamStarted=0;streamId1At=streamId72At=-1;
        tearingDown=false;
    }
    private void closeSppResources(String reason){
        cancelSppTimer();SppProbe old=spp;spp=null;sppConnected=false;expectedBleId=null;bootstrapScan=false;eraseProof();
        if(old!=null){old.close();log("SPP_CLOSE",reason);}
    }
    boolean permitted(){return checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)==PackageManager.PERMISSION_GRANTED&&checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED;}
    private boolean checkBT(){
        try{return permitted()&&adapter!=null&&adapter.isEnabled();}catch(Exception e){return false;}
    }
    void setUiVisible(boolean visible){uiVisible=visible;}
    boolean isActive(){return requested||stopping;}
    boolean isStopping(){return stopping;}
    boolean isChoosing(){return choosing;}
    boolean isExporting(){return exporting;}
    boolean hasRemembered(){return !rememberedAddress.isEmpty();}
    int interval(){return interval;}
    String status(){return state;}
    String detail(){return detail;}
    String selectedInfo(){
        String name=selected!=null?selected.title():rememberedName;
        if(name.isEmpty())return "車両未選択";
        String addr=selected!=null?selected.address:rememberedAddress;
        return name+(selected!=null&&!selected.type().isEmpty()?" / "+selected.type():"")+"\n"+addr;
    }
    String signal(){
        if(selected==null||selected.rssi==Integer.MIN_VALUE)return "RSSI —";
        String age=connected&&lastRssiAt>0?" / "+Math.max(0,(now()-lastRssiAt)/1000)+"秒前":" / 探索時";
        return "RSSI "+selected.rssi+" dBm"+age;
    }
    String telemetryStatus(){return stats.summary()+"\n"+telemetry.status();}
    boolean fresh(int index){
        long at=index==MonitorValues.ODO?streamId72At:streamId1At;
        return requested&&!changingInterval&&discovery!=null&&discovery.liveActive()&&at>=0&&now()-at<=Math.max(2000,interval*3L);
    }
    String value(int index){return MonitorValues.value(index,lastId1,lastId72);}
    // Meter uses only current-stream data; ID 1 and ID 72 validity are independent.
    MeterValues meterValues(){return MeterValues.from(lastId1,lastId72,fresh(0),fresh(MonitorValues.ODO));}
    boolean canArmAcceleration(){
        return !acceleration.busy()&&fresh(1)&&now()-lastId1At<=AccelerationRuns.maxGap(interval)&&AccelerationRuns.validSpeed(MonitorValues.numeric(1,lastId1,null));
    }
    boolean armAcceleration(){
        return canArmAcceleration()&&acceleration.arm(MonitorValues.numeric(1,lastId1,null),lastId1At);
    }
    AccelerationRuns.Snapshot accelerationSnapshot(){return acceleration.snapshot(now());}
    String lastAge(){return lastId1At<0?"未取得":"最終取得 "+Math.max(0,(now()-lastId1At)/1000)+" 秒前"+(lastId72At<0?" / 距離未取得":fresh(MonitorValues.ODO)?"":" / 距離未更新");}
    List<Device> candidates(){
        List<Device> list=new ArrayList<>();for(Device d:devices.values())if(d.seen&&d.matches())list.add(d);
        list.sort((a,b)->Integer.compare(b.rssi,a.rssi));return list;
    }
    void choose(String address){
        if(!requested||!choosing||gatt!=null||spp!=null)return;
        Device d=devices.get(address);if(d==null||!d.seen||!d.matches())return;chooseDevice(d);
    }
    private void chooseDevice(Device d){
        choosing=false;
        if(!d.address.equalsIgnoreCase(rememberedAddress)){lastId1=lastId72=null;lastId1At=lastId72At=-1;}
        selected=d;rememberedAddress=d.address;rememberedName=d.title();
        prefs().edit().putString(ADDRESS,rememberedAddress).putString(NAME,rememberedName).apply();
        log("SELECT",d.title()+" "+d.address+" "+d.type()+" RSSI="+d.rssi);
        connectSpp();
    }
    void forgetVehicle(){
        if(isActive())return;
        selected=null;rememberedAddress=rememberedName="";lastId1=lastId72=null;lastId1At=lastId72At=-1;devices.clear();stats.reset(interval);
        prefs().edit().remove(ADDRESS).remove(NAME).apply();log("SELECT","車両選択を解除");
    }
    void setInterval(int value){
        value=validateInterval(value);if(interval==value)return;
        interval=value;prefs().edit().putInt(INTERVAL,value).apply();log("INTERVAL","requested_ms="+value);
    }
    void export(Consumer<File> complete,Consumer<Exception> fail){
        if(exporting)return;exporting=true;log("EXPORT","診断ZIP作成");
        String summary="State "+state+" / "+detail+"\nSelected "+selectedInfo()+"\n"+signal()+"\nAuthenticated "+authenticated+"\nRX "+rxCount+" / "+rxBytes+" bytes\n"+stats.summary()+"\nID1 and ID72 only; raw records; 16 MiB rolling logs. Injection and ISC units, correction rates and fuel states interpreted provisionally.\n";
        summary+=telemetry.status()+"\n";
        journal.export(summary,file->handler.post(()->{exporting=false;complete.accept(file);}),ex->handler.post(()->{exporting=false;fail.accept(ex);}));
    }
    private void log(String tag,String msg){
        if(destroyed)return;
        Date d=new Date();
        journal.append(dateClock.format(d)+" +"+(now()-begin)+"ms ["+tag+"] "+msg);
        // Only state/control events on the small in-memory console (raw is saved to file).
        if(!msg.startsWith("RECORD_DATA ")){recent.addLast(clock.format(d)+" ["+tag+"] "+msg);while(recent.size()>80)recent.removeFirst();}
    }
    String recentLog(){return String.join("\n",recent);}
    private void error(String op,Exception e){log("ERROR",op+" "+e.getClass().getSimpleName()+": "+e.getMessage());}
    private static String hex(byte[] b){return b==null?"-":RecordValues.hex(b);}
    @Override public void onDestroy(){
        requested=false;stopping=false;disconnectResources("Service終了");releaseForeground();
        destroyed=true;try{unregisterReceiver(receiver);}catch(Exception ignored){}
        handler.removeCallbacksAndMessages(null);journal.close();super.onDestroy();
    }
    private static final class ProtocolWrite {
        final UUID uuid;final byte[] bytes;final String label;final Runnable complete;final RecordTransfer.ReadResult read;
        ProtocolWrite(UUID uuid,byte[] bytes,String label,Runnable complete){
            this.uuid=uuid;this.bytes=bytes;this.label=label;this.complete=complete;this.read=null;
        }
        ProtocolWrite(UUID uuid,String label,RecordTransfer.ReadResult read){
            this.uuid=uuid;this.bytes=null;this.label=label;this.complete=null;this.read=read;
        }
    }
    static final class Device {
        final BluetoothDevice remote; final String address;
        String name=""; String services=""; byte[] advertisement;
        int rssi=Integer.MIN_VALUE; boolean seen, bonded, connectable;
        Device(BluetoothDevice b) {remote=b; address=b.getAddress();}
        boolean matches() { String s=name.toUpperCase(Locale.ROOT); return s.startsWith("YCCU_")||s.startsWith("YSCCU_")||s.contains("YAMAHA"); }
        String type() {
            String s=name.toUpperCase(Locale.ROOT);
            int i=s.startsWith("YCCU_")?5:s.startsWith("YSCCU_")?6:-1;
            if (i>=0 && s.length()>=i+4) {
                String prefix=s.substring(i,i+4);
                switch(prefix) {
                    case "0006": return "LinkCard42";
                    case "0010": return "LinkCard5";
                    case "0015": return "LinkBox2";
                    case "0008": return "SCCU2";
                    case "0000": return "SCCU1";
                    case "0020": return "SCCU2 EV";
                }
            }
            return "";
        }
        String title() {return name.isEmpty()?"名称なし":name;}
    }

    private static final class Op {
        final BluetoothGattCharacteristic characteristic;
        final BluetoothGattDescriptor descriptor; final byte[] value;
        Op(BluetoothGattCharacteristic c, BluetoothGattDescriptor d, byte[] v) {characteristic=c;descriptor=d;value=v;}
        String key() { return key(characteristic); }
        static String key(BluetoothGattCharacteristic c) { return c.getService().getUuid()+"/"+c.getUuid()+"#"+c.getInstanceId(); }
    }

    private Device device(BluetoothDevice b){
        Device d=devices.get(b.getAddress());if(d==null){d=new Device(b);devices.put(d.address,d);}return d;
    }
    private String safeName(BluetoothDevice b){
        try{String s=b.getName();return s==null?"":s.replace('\n',' ').replace('\r',' ');}catch(Exception e){return "";}
    }
    private boolean yamaha(String s){s=s.toUpperCase(Locale.ROOT);return s.startsWith("YCCU_")||s.startsWith("YSCCU_")||s.contains("YAMAHA");}
    private void listBonded(){
        for(Device d:devices.values())d.bonded=false;
        for(BluetoothDevice b:adapter.getBondedDevices()){
            String name=safeName(b);if(!yamaha(name)&&!b.getAddress().equalsIgnoreCase(rememberedAddress))continue;
            Device d=device(b);d.bonded=true;if(!name.isEmpty())d.name=name;
        }
    }
    private void startScan(boolean bootstrap){
        if(!requested||scan!=null||gatt!=null||!checkBT())return;
        bootstrapScan=bootstrap;
        try{
            listBonded();
            scanner=adapter.getBluetoothLeScanner();if(scanner==null){failConnection("BLE探索不可");return;}
            if(!bootstrap)for(Device d:devices.values()){d.seen=false;d.rssi=Integer.MIN_VALUE;}
            List<ScanFilter> filters=new ArrayList<>();
            if(bootstrap&&expectedBleId!=null)filters.add(new ScanFilter.Builder().setDeviceName("YCCU_"+expectedBleId).build());
            else if(!rememberedAddress.isEmpty()){
                filters.add(new ScanFilter.Builder().setDeviceAddress(rememberedAddress).build());
                if(!rememberedName.isEmpty())filters.add(new ScanFilter.Builder().setDeviceName(rememberedName).build());
            }else if(!uiVisible){
                // Known, paired CCUs permit filtered scanning even with the screen off.
                for(Device d:devices.values())if(d.bonded&&d.matches()){
                    filters.add(new ScanFilter.Builder().setDeviceAddress(d.address).build());
                    if(!d.name.isEmpty())filters.add(new ScanFilter.Builder().setDeviceName(d.name).build());
                }
            }
            ScanCallback sc=new ScanCallback(){
                @Override public void onScanResult(int type,ScanResult r){handler.post(()->handleScan(this,r));}
                @Override public void onBatchScanResults(List<ScanResult> r){handler.post(()->{for(ScanResult x:r)handleScan(this,x);});}
                @Override public void onScanFailed(int n){handler.post(()->{if(scan==this)failConnection("BLE探索失敗 code="+n);});}
            };
            scan=sc;state=bootstrap?"SPP接続済み・BLE探索中":"CCU探索中";
            long duration=bootstrap?15000:rememberedAddress.isEmpty()?FIRST_SCAN_MS:RETRY_SCAN_MS;
            log("SCAN","start bootstrap="+bootstrap+" duration_ms="+duration+" filters="+filters.size());
            scanner.startScan(filters.isEmpty()?null:filters,new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),sc);
            scanTimeout=()->{if(scan==sc)scanFinished(bootstrap);};handler.postDelayed(scanTimeout,duration);
        }catch(Exception e){error("scan",e);failConnection("BLE探索開始失敗");}
    }
    private void handleScan(ScanCallback from,ScanResult r){
        if(scan!=from||destroyed||!requested||r==null)return;
        ScanRecord rec=r.getScanRecord();String alias=rec==null?null:rec.getDeviceName();
        if(alias==null||alias.isEmpty())alias=safeName(r.getDevice());
        if(!yamaha(alias)&&!r.getDevice().getAddress().equalsIgnoreCase(rememberedAddress))return;
        Device d=device(r.getDevice());boolean first=!d.seen,wasConnectable=d.connectable;
        d.seen=true;d.rssi=r.getRssi();d.connectable=r.isConnectable();
        if(alias!=null&&!alias.isEmpty())d.name=alias.replace('\n',' ').replace('\r',' ');
        try{d.bonded=d.remote.getBondState()==BluetoothDevice.BOND_BONDED;}catch(Exception ignored){}
        if(rec!=null){d.advertisement=rec.getBytes();d.services=String.valueOf(rec.getServiceUuids());}
        if(first||wasConnectable!=d.connectable)log("ADV",d.title()+" "+d.address+" RSSI="+d.rssi+" connectable="+d.connectable);
        if(bootstrapScan){
            if(spp!=null&&expectedBleId!=null&&d.connectable&&alias.equalsIgnoreCase("YCCU_"+expectedBleId)){
                log("BOOTSTRAP","SPP応答と一致する接続可能なBLE広告");
                selected=d;stopScan("bootstrap match");connect();
            }
            return;
        }
        if(!rememberedAddress.isEmpty()&&(d.address.equalsIgnoreCase(rememberedAddress)||(d.bonded&&d.title().equalsIgnoreCase(rememberedName)))){
            selected=d;stopScan("remembered vehicle");connectSpp();
        }
    }
    private void scanFinished(boolean bootstrap){
        stopScan("scan complete");
        if(!requested)return;
        if(bootstrap){failConnection("BLE接続可能な広告が見つかりません");return;}
        if(!rememberedAddress.isEmpty()){state="車両再探索待ち";detail="登録車両が圏外またはキーOFF";retryAt=now()+6500;return;}
        List<Device> found=candidates();
        if(found.size()==1){chooseDevice(found.get(0));return;}
        if(found.size()>1){choosing=true;state="車両選択待ち";detail="接続するCCUを選択";return;}
        state="車両再探索待ち";detail="車両が見つかりません";retryAt=now()+6500;
    }
    private void stopScan(String reason){
        if(scanTimeout!=null){handler.removeCallbacks(scanTimeout);scanTimeout=null;}
        ScanCallback old=scan;scan=null;
        if(old!=null){try{if(scanner!=null)scanner.stopScan(old);}catch(Exception e){error("stop scan",e);}log("SCAN","stop "+reason);}
        scanner=null;bootstrapScan=false;
    }
    private void connectSpp() {
        if(selected==null||spp!=null||gatt!=null||!checkBT())return;
        if(!selected.matches()){
            return;
        }
        try {
            if(selected.remote.getBondState()!=BluetoothDevice.BOND_BONDED){
                state="Androidで車両のペアリングが必要";
                log("SPP","ペアリング済みの機器を選択してください");
                retryAt=now()+10000;
                return;
            }
            stopScan("SPP開始");
            adapter.cancelDiscovery();
            state="SPP接続中";sppConnected=false;expectedBleId=null;
            log("SPP","接続開始 "+selected.title()+" / "+selected.address);
            SppProbe session=new SppProbe(selected.remote,new SppProbe.Listener(){
                @Override public void connected(SppProbe s){handler.post(()->{
                    if(spp!=s||destroyed)return;
                    sppConnected=true;state="SPP接続済み・応答待ち";
                    log("SPP","RFCOMM 接続成功");armSppTimer(s,12000,"BLE接続情報の応答タイムアウト");
                    
                });}
                @Override public void event(SppProbe s,String message){handler.post(()->{if(spp==s&&!destroyed)log("SPP",message);});}
                @Override public void information(SppProbe s,String id,byte[] proof){handler.post(()->{
                    if(spp!=s||destroyed){Arrays.fill(proof,(byte)0);return;}
                    if(expectedBleId!=null){Arrays.fill(proof,(byte)0);log("SPP","追加のBLE接続情報応答 (credential omitted)");return;}
                    cancelSppTimer();expectedBleId=id;
                    eraseProof();sessionProof=proof;
                    rxCount++;rxBytes+=22;
                    log("SPP_RX","BLE接続情報を受信 / CCUID="+id+" / pairing field=6 bytes (内容非保存)");
                    state="SPP接続済み・BLE探索中";
                    if(scan!=null)stopScan("bootstrap応答");
                    startScan(true);
                });}
                @Override public void ended(SppProbe s,String reason){handler.post(()->{
                    if(spp!=s||destroyed)return;
                    log("SPP","session ended: "+reason);
                    failConnection("SPP切断: "+reason);
                    
                });}
            });
            spp=session;armSppTimer(session,25000,"RFCOMM接続タイムアウト");session.start();
        }catch(Exception e){error("SPP connect",e);failConnection("SPP開始失敗");}
    }
    private void armSppTimer(SppProbe session,long millis,String reason){
        cancelSppTimer();
        sppTimeout=()->{if(spp==session){log("TIMEOUT",reason);failConnection(reason);}};
        handler.postDelayed(sppTimeout,millis);
    }
    private void cancelSppTimer(){if(sppTimeout!=null){handler.removeCallbacks(sppTimeout);sppTimeout=null;}}
    private void connect() {
        if(selected==null||gatt!=null||!checkBT())return;
        bootstrapScan=false;stopScan("接続開始");mtu=23;state=sppConnected?"SPP接続済み・BLE接続中":"BLE接続中";connected=false;ready=false;opBlocked=false;subscribed.clear();
        
        try {
            log("CONNECT","BLE GATT "+selected.title()+" "+selected.address+" bond="+selected.remote.getBondState());
            gatt=selected.remote.connectGatt(this,false,callback,BluetoothDevice.TRANSPORT_LE);
            if(gatt==null){closeGatt("connectGatt=null");return;}
            connectionTimeout=()->closeGatt("接続・サービス探索タイムアウト");handler.postDelayed(connectionTimeout,CONNECT_MS);
            
        }catch(Exception e){error("connect",e);closeGatt("接続失敗");}
    }
    private void runGatt(BluetoothGatt g, Runnable action) {
        handler.post(()->{if(!destroyed&&gatt==g){try{action.run();}catch(Exception e){error("GATT callback",e);failConnection("GATT処理エラー");}}});
    }
    private final BluetoothGattCallback callback=new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g,int status,int newState) {
            runGatt(g,()->{
                log("GATT","connection status="+status+" state="+newState);
                if(newState==BluetoothProfile.STATE_CONNECTED&&status==BluetoothGatt.GATT_SUCCESS){
                    connected=true;state=sppConnected?"SPP＋BLE接続済み・探索中":"BLE接続済み・探索中";
                    try{boolean ok=g.discoverServices();log("GATT","discoverServices="+ok);if(!ok)closeGatt("サービス探索開始失敗");}
                    catch(Exception e){error("discover",e);closeGatt("サービス探索失敗");}
                }else if(newState==BluetoothProfile.STATE_DISCONNECTED||status!=BluetoothGatt.GATT_SUCCESS){
                    closeGatt("車両切断 / status="+status);
                }
            });
        }
        @Override public void onServicesDiscovered(BluetoothGatt g,int status){
            runGatt(g,()->{
                log("GATT","services discovered status="+status);
                if(connectionTimeout!=null){handler.removeCallbacks(connectionTimeout);connectionTimeout=null;}
                if(status!=BluetoothGatt.GATT_SUCCESS){closeGatt("サービス探索失敗 status="+status);return;}
                int chars=0,readable=0,notifiable=0;
                try {
                    for(BluetoothGattService s:g.getServices()){
                        log("SERVICE",s.getUuid()+" type="+s.getType()+" instance="+s.getInstanceId());
                        for(BluetoothGattCharacteristic c:s.getCharacteristics()){
                            chars++;int p=c.getProperties();
                            if((p&BluetoothGattCharacteristic.PROPERTY_READ)!=0)readable++;
                            if((p&(BluetoothGattCharacteristic.PROPERTY_NOTIFY|BluetoothGattCharacteristic.PROPERTY_INDICATE))!=0 && c.getDescriptor(CCCD)!=null)notifiable++;
                            log("CHAR",s.getUuid()+"/"+c.getUuid()+" instance="+c.getInstanceId()+" properties="+prop(p));
                            for(BluetoothGattDescriptor d:c.getDescriptors())log("DESC",c.getUuid()+"/"+d.getUuid());
                        }
                    }
                    ready=true;state="BLE接続済み";
                    log("GATT","inventory services="+g.getServices().size()+" chars="+chars+" readable="+readable+" notifiable="+notifiable);
                    beginAuthentication();
                }catch(Exception e){error("service inventory",e);closeGatt("サービス一覧取得失敗");}
                
            });
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] value){
            byte[] v=value.clone();runGatt(g,()->notifyResult(c,v));
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){
            byte[] v=c.getValue();if(v!=null){byte[] copy=v.clone();runGatt(g,()->notifyResult(c,copy));}
        }
        @Override public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] value,int status){
            byte[] v=value==null?new byte[0]:value.clone();runGatt(g,()->readResult(c,v,status));
        }
        @Override public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic c,int status){
            byte[] v=c.getValue();byte[] copy=v==null?new byte[0]:v.clone();runGatt(g,()->readResult(c,copy,status));
        }
        @Override public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int status){
            runGatt(g,()->{
                log("CCCD","write status="+status+" char="+d.getCharacteristic().getUuid());
                if(pending!=null&&pending.descriptor==d){
                    if(status==BluetoothGatt.GATT_SUCCESS)subscribed.add(pending.key());
                    else try{g.setCharacteristicNotification(pending.characteristic,false);}catch(Exception ignored){}
                    finishOp();
                }
            });
        }
        @Override public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int status){
            runGatt(g,()->{
                if(auth!=null){
                    clearAuthWrite();
                    auth.onWrite(c.getUuid(),status);
                }else if(protocolPending!=null&&protocolPending.read==null&&protocolPending.uuid.equals(c.getUuid())){
                    ProtocolWrite done=protocolPending;protocolPending=null;
                    if(protocolTimeout!=null){handler.removeCallbacks(protocolTimeout);protocolTimeout=null;}
                    log("PROTOCOL_TX",done.label+" status="+status);
                    if(status!=BluetoothGatt.GATT_SUCCESS){closeGatt("Protocol write failed: "+done.label);return;}
                    if(done.complete!=null)done.complete.run();
                    pumpProtocol();
                }
            });
        }
        @Override public void onReadRemoteRssi(BluetoothGatt g,int rssi,int status){
            runGatt(g,()->{
                if(!rssiPending)return;
                rssiPending=false;rssiTimeoutAt=0;
                if(status==BluetoothGatt.GATT_SUCCESS&&selected!=null){selected.rssi=rssi;lastRssiAt=now();}
                pumpProtocol();
            });
        }
        @Override public void onMtuChanged(BluetoothGatt g,int negotiated,int status){runGatt(g,()->{
            log("GATT","mtu="+negotiated+" status="+status);
            if(status==BluetoothGatt.GATT_SUCCESS)mtu=Math.max(23,negotiated);
            if(authPreparing&&authMtuPending){
                authMtuPending=false;enqueueSubscriptions();
            }
        });}
    };
    private void eraseProof(){
        if(sessionProof!=null){Arrays.fill(sessionProof,(byte)0);sessionProof=null;}
    }
    private BluetoothGattCharacteristic authCharacteristic(UUID uuid){
        if(gatt==null)return null;
        BluetoothGattService service=gatt.getService(LinkCardAuth.SERVICE);
        return service==null?null:service.getCharacteristic(uuid);
    }
    private boolean hasSubscribed(UUID uuid){
        BluetoothGattCharacteristic c=authCharacteristic(uuid);
        return c!=null&&subscribed.contains(Op.key(c));
    }
    private void beginAuthentication(){
        if(!ready||!sppConnected||sessionProof==null||pending!=null||
            !operations.isEmpty()||opBlocked||authenticated||authFailed||authPreparing||auth!=null)return;
        for(UUID uuid:new UUID[]{LinkCardAuth.COMMAND,LinkCardAuth.RESPONSE,LinkCardAuth.STATUS,LinkCardAuth.CONTROL,LinkCardAuth.DATA}){
            if(authCharacteristic(uuid)==null){finishAuthentication(false,"Required GATT characteristic missing");return;}
        }
        authPreparing=true;
        state="認証準備中";
        
        authTimeout=()->{
            if(auth!=null)auth.timeout();
            else if(authPreparing)finishAuthentication(false,"Authentication preparation timeout");
        };
        handler.postDelayed(authTimeout,25000);
        log("AUTH","Starting normal authentication with fresh vehicle session information (redacted)");
        
        try{
            authMtuPending=gatt.requestMtu(512);
            log("AUTH","MTU request started="+authMtuPending);
            if(!authMtuPending)enqueueSubscriptions();
        }catch(Exception e){finishAuthentication(false,"MTU request error: "+e.getClass().getSimpleName());}
    }
    private void startAuthenticationTransfer(){
        if(!authPreparing||authMtuPending)return;
        if(!hasSubscribed(LinkCardAuth.RESPONSE)||!hasSubscribed(LinkCardAuth.STATUS)){
            finishAuthentication(false,"Required response/status subscriptions not enabled");return;
        }
        if(sessionProof==null){finishAuthentication(false,"Session information unavailable");return;}
        authPreparing=false;
        state="認証中";
        
        auth=new LinkCardAuth(new LinkCardAuth.Host(){
            @Override public boolean read(UUID uuid){
                BluetoothGattCharacteristic c=authCharacteristic(uuid);
                try{return gatt!=null&&c!=null&&gatt.readCharacteristic(c);}
                catch(Exception e){return false;}
            }
            @Override public boolean write(UUID uuid,byte[] value){
                BluetoothGattCharacteristic c=authCharacteristic(uuid);
                if(gatt==null||c==null)return false;
                clearAuthWrite();
                authWriteBuffer=value.clone();
                authWriteCharacteristic=c;
                boolean ok;
                try{
                    if(Build.VERSION.SDK_INT>=33)
                        ok=gatt.writeCharacteristic(c,authWriteBuffer,BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)==BluetoothStatusCodes.SUCCESS;
                    else {
                        c.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                        c.setValue(authWriteBuffer);
                        ok=gatt.writeCharacteristic(c);
                    }
                }catch(Exception e){ok=false;}
                if(!ok)clearAuthWrite();
                return ok;
            }
            @Override public void event(String message){log("AUTH",message);}
            @Override public void finished(boolean ok,String reason){finishAuthentication(ok,reason);}
        },sessionProof,mtu);
        eraseProof();
        auth.start();
    }
    private void clearAuthWrite(){
        if(authWriteBuffer!=null){Arrays.fill(authWriteBuffer,(byte)0);authWriteBuffer=null;}
        if(authWriteCharacteristic!=null){
            if(Build.VERSION.SDK_INT<33)try{authWriteCharacteristic.setValue(new byte[0]);}catch(Exception ignored){}
            authWriteCharacteristic=null;
        }
    }
    private void finishAuthentication(boolean ok,String reason){
        if(authTimeout!=null){handler.removeCallbacks(authTimeout);authTimeout=null;}
        LinkCardAuth old=auth;auth=null;if(old!=null)old.cancel();
        authPreparing=false;authMtuPending=false;authenticated=ok;authFailed=!ok;
        eraseProof();clearAuthWrite();
        if(!ok){opBlocked=true;operations.clear();pending=null;}
        state=ok?"認証成功":"認証失敗";
        
        log("AUTH_RESULT",(ok?"SUCCESS: ":"FAILED: ")+reason);
        if(ok)startProtocol();else {clearEarlyProtocol();closeGatt(reason);}
        
    }
    private void clearEarlyProtocol(){
        if(earlyTransfer!=null)Arrays.fill(earlyTransfer,(byte)0);
        if(earlyAlive!=null)Arrays.fill(earlyAlive,(byte)0);
        earlyTransfer=null;earlyAlive=null;
    }
    private void startProtocol(){
        discovery=new VehicleDiscovery(new VehicleDiscovery.Host(){
            @Override public void send(UUID uuid,byte[] bytes,String label,Runnable complete){
                if(discovery==null||gatt==null)return;
                if(protocolQueue.size()>=32){closeGatt("Protocol queue overflow");return;}
                protocolQueue.add(new ProtocolWrite(uuid,bytes,label,complete));pumpProtocol();
            }
            @Override public void read(UUID uuid,String label,RecordTransfer.ReadResult callback){
                if(discovery==null||gatt==null)return;
                if(protocolQueue.size()>=32){closeGatt("Protocol queue overflow");return;}
                protocolQueue.add(new ProtocolWrite(uuid,label,callback));pumpProtocol();
            }
            @Override public void event(String text){
                if(text.startsWith("DDT_V2_COMPLETE")||text.startsWith("DDT_MESSAGE cmd=0x010F")||text.startsWith("LIVE_FRAME "))return;
                log("VEHICLE",text);
            }
            @Override public void recordReceived(int id,byte[] raw){receiveTelemetry(id,raw);}
            @Override public void monitorFrame(byte[] id1,byte[] id72){
                if(requested&&!changingInterval&&discovery!=null){
                    telemetry.append(System.currentTimeMillis(),id1,id72,discovery.liveInterval(),logBoundary);
                    logBoundary=false;
                }
            }
            @Override public void changed(){}
            @Override public long now(){return SystemClock.elapsedRealtime();}
            @Override public void fatal(String reason){closeGatt(reason);}
        });
        
        if(earlyAlive!=null&&discovery!=null)discovery.onNotify(LinkCardAuth.RESPONSE,earlyAlive);
        if(earlyTransfer!=null&&discovery!=null)discovery.onNotify(VehicleDiscovery.RX_START,earlyTransfer);
        clearEarlyProtocol();
        if(discovery!=null){state="対応ID確認中";discovery.start();}
    }
    private void pumpProtocol(){
        if(gatt==null||discovery==null||protocolPending!=null||pending!=null||auth!=null||opBlocked||rssiPending)return;
        ProtocolWrite op=protocolQueue.poll();if(op==null)return;
        BluetoothGattCharacteristic c=authCharacteristic(op.uuid);
        protocolPending=op;
        boolean ok=false;
        try{
            if(c!=null){
                if(op.read!=null)ok=gatt.readCharacteristic(c);
                else if(Build.VERSION.SDK_INT>=33)
                    ok=gatt.writeCharacteristic(c,op.bytes,BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)==BluetoothStatusCodes.SUCCESS;
                else{c.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);c.setValue(op.bytes);ok=gatt.writeCharacteristic(c);}
            }
        }catch(Exception ignored){}
        log(op.read==null?"PROTOCOL_TX":"PROTOCOL_READ",op.label+" started="+ok);
        if(!ok){closeGatt("Protocol operation not started: "+op.label);return;}
        protocolTimeout=()->{if(protocolPending==op)closeGatt("Protocol operation timeout: "+op.label);};
        handler.postDelayed(protocolTimeout,OP_MS);
    }
    private void stopProtocol(){
        discovery=null;protocolPending=null;protocolQueue.clear();clearEarlyProtocol();
        
        if(protocolTimeout!=null){handler.removeCallbacks(protocolTimeout);protocolTimeout=null;}
    }
    private void cancelAuthentication(){
        if(authTimeout!=null){handler.removeCallbacks(authTimeout);authTimeout=null;}
        LinkCardAuth old=auth;auth=null;if(old!=null)old.cancel();
        authPreparing=false;authMtuPending=false;authenticated=false;authFailed=false;
        clearAuthWrite();
    }
    private String prop(int p) {
        StringBuilder s=new StringBuilder(String.format(Locale.US,"0x%02X",p));
        if((p&2)!=0)s.append(" READ");if((p&4)!=0)s.append(" WRITE_NO_RESPONSE");if((p&8)!=0)s.append(" WRITE");
        if((p&16)!=0)s.append(" NOTIFY");if((p&32)!=0)s.append(" INDICATE");return s.toString();
    }
    private void enqueueSubscriptions() {
        if(gatt==null||!ready||pending!=null||opBlocked||authenticated||!permitted())return;
        try{
            for(BluetoothGattService s:gatt.getServices())for(BluetoothGattCharacteristic c:s.getCharacteristics()){
                int props=c.getProperties();
                if((props&(BluetoothGattCharacteristic.PROPERTY_NOTIFY|BluetoothGattCharacteristic.PROPERTY_INDICATE))!=0) {
                    BluetoothGattDescriptor d=c.getDescriptor(CCCD);
                    if(d!=null){
                        Op op=new Op(c,d,(props&BluetoothGattCharacteristic.PROPERTY_NOTIFY)!=0?BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE:BluetoothGattDescriptor.ENABLE_INDICATION_VALUE);
                        if(!subscribed.contains(op.key()))operations.add(op);
                    }
                }
            }
            log("GATT","通知購読 queue="+operations.size());pump();
        }catch(Exception e){error("enqueue",e);operations.clear();}
    }
    private void pump() {
        if(gatt==null||!ready||opBlocked)return;
        pending=operations.poll();
        if(pending==null){
            log("GATT","診断操作完了 / subscriptions="+subscribed.size());
            if(authPreparing&&!authMtuPending)startAuthenticationTransfer();
            return;
        }
        Op op=pending;boolean ok=false;
        try{
            boolean local=gatt.setCharacteristicNotification(op.characteristic,true);
            if(local){
                if(Build.VERSION.SDK_INT>=33)ok=gatt.writeDescriptor(op.descriptor,op.value)==BluetoothStatusCodes.SUCCESS;
                else{op.descriptor.setValue(op.value);ok=gatt.writeDescriptor(op.descriptor);}
            }
            log("CCCD","subscribe "+op.key()+" started="+ok);
            if(!ok&&local)gatt.setCharacteristicNotification(op.characteristic,false);
        }catch(Exception e){error("GATT operation",e);}
        if(!ok){log("GATT","operation not started "+op.key());pending=null;BluetoothGatt current=gatt;handler.post(()->{if(gatt==current&&!destroyed)pump();});return;}
        operationTimeout=()->{
            if(pending==op){
                log("TIMEOUT","GATT操作タイムアウト "+op.key()+" / 再接続してください");
                pending=null;operations.clear();opBlocked=true;
                if(authPreparing)finishAuthentication(false,"Notification subscription timeout");
                
            }
        };handler.postDelayed(operationTimeout,OP_MS);
    }
    private void readResult(BluetoothGattCharacteristic c,byte[] value,int status) {
        if(auth!=null&&LinkCardAuth.STATUS.equals(c.getUuid())){
            log("AUTH_READ","transfer status / status="+status+" len="+value.length);
            if(status==BluetoothGatt.GATT_SUCCESS){rxCount++;rxBytes+=value.length;}
            auth.onRead(c.getUuid(),value,status);
            Arrays.fill(value,(byte)0);return;
        }
        if(protocolPending!=null&&protocolPending.read!=null&&protocolPending.uuid.equals(c.getUuid())){
            ProtocolWrite done=protocolPending;protocolPending=null;
            if(protocolTimeout!=null){handler.removeCallbacks(protocolTimeout);protocolTimeout=null;}
            log("PROTOCOL_READ",done.label+" status="+status+" len="+value.length);
            if(status!=BluetoothGatt.GATT_SUCCESS){closeGatt("Protocol read failed: "+done.label);return;}
            rxCount++;rxBytes+=value.length;
            done.read.received(value);pumpProtocol();return;
        }
        log("READ","result "+c.getUuid()+" status="+status);
        if(status==BluetoothGatt.GATT_SUCCESS)receive("READ_RX",c,value);
    }
    private void finishOp() {
        if(operationTimeout!=null){handler.removeCallbacks(operationTimeout);operationTimeout=null;}
        pending=null;pump();
    }
    private void notifyResult(BluetoothGattCharacteristic c,byte[] value){
        // During authentication, never render raw incoming application-channel data.
        UUID uuid=c.getUuid();
        boolean wasAuthenticating=authPreparing||auth!=null;
        boolean redact=wasAuthenticating||isAuthenticationMessage(c,value)||
                (LinkCardAuth.RESPONSE.equals(uuid)&&value.length>=2&&VehicleDiscovery.u16(value,0)==0x10b)||
                VehicleDiscovery.RX_START.equals(uuid)||VehicleDiscovery.RX_DATA.equals(uuid)||
                VehicleDiscovery.RX_V2.equals(uuid)||VehicleDiscovery.RX_V3.equals(uuid);
        if(wasAuthenticating){
            if(VehicleDiscovery.RX_START.equals(uuid)&&value.length==4){
                if(earlyTransfer!=null)Arrays.fill(earlyTransfer,(byte)0);
                earlyTransfer=value.clone();
            }else if(LinkCardAuth.RESPONSE.equals(uuid)&&value.length==3&&VehicleDiscovery.u16(value,0)==0x135){
                if(earlyAlive!=null)Arrays.fill(earlyAlive,(byte)0);
                earlyAlive=value.clone();
            }
        }
        if(auth!=null)auth.onNotify(uuid,value);
        if(!wasAuthenticating&&discovery!=null)redact|=discovery.onNotify(uuid,value);
        rxCount++;rxBytes+=value.length;
        if(!VehicleDiscovery.RX_V2.equals(uuid)||wasAuthenticating)log("NOTIFY",c.getService().getUuid()+"/"+c.getUuid()+" len="+value.length+(redact?" (payload redacted)":" "+hex(value)));
        
        if(redact)Arrays.fill(value,(byte)0);
    }
    private boolean isAuthenticationMessage(BluetoothGattCharacteristic c,byte[] value){
        if(!LinkCardAuth.RESPONSE.equals(c.getUuid())||value.length<2)return false;
        int cmd=((value[0]&255)<<8)|(value[1]&255);
        return cmd==0x0015||cmd==0x0101||cmd==0x0102;
    }
    private void receive(String tag,BluetoothGattCharacteristic c,byte[] value) {
        rxCount++;rxBytes+=value.length;
        log(tag,c.getService().getUuid()+"/"+c.getUuid()+" len="+value.length+" "+(isAuthenticationMessage(c,value)?"(payload redacted)":hex(value)));
        
    }
    private void closeGatt(String reason){failConnection(reason);}
    private void closeGattResources(String reason) {
        stopProtocol();cancelAuthentication();rssiPending=false;rssiTimeoutAt=0;rssiUnavailable=false;lastRssiAt=0;
        if(connectionTimeout!=null){handler.removeCallbacks(connectionTimeout);connectionTimeout=null;}
        if(operationTimeout!=null){handler.removeCallbacks(operationTimeout);operationTimeout=null;}
        BluetoothGatt old=gatt;gatt=null;ready=false;connected=false;opBlocked=false;
        operations.clear();pending=null;subscribed.clear();
        if(old!=null){
            try{old.disconnect();}catch(Exception ignored){}
            try{old.close();}catch(Exception ignored){}
            log("CLOSE",reason);
        }
        state=sppConnected?"SPP接続済み・BLE未接続":"未接続";
    }
}
