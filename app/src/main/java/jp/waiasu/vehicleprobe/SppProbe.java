package jp.waiasu.vehicleprobe;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;

/** A single-purpose RFCOMM bootstrap session, with no general-purpose write API. */
final class SppProbe {
    private static final UUID LINKCARD=UUID.fromString("00008911-0000-1000-8000-00805f9b34fb");
    private static final byte[] REQUEST={1,0,0,0,2,1,0x39,4};
    private static final int RESPONSE=314;
    interface Listener {
        void connected(SppProbe session);
        void event(SppProbe session,String message);
        void information(SppProbe session,String ccuid,byte[] sessionProof);
        void ended(SppProbe session,String reason);
    }
    private final BluetoothDevice device;
    private final Listener listener;
    private volatile boolean stopped;
    private BluetoothSocket socket;
    SppProbe(BluetoothDevice device,Listener listener) {
        this.device=device;this.listener=listener;
    }
    void start() {
        new Thread(this::run,"vehicle-spp-probe").start();
    }
    private void run() {
        String end="remote closed";
        try {
            BluetoothSocket newSocket=device.createRfcommSocketToServiceRecord(LINKCARD);
            synchronized(this) {
                if(stopped){newSocket.close();return;}
                socket=newSocket;
            }
            listener.event(this,"RFCOMM connect start "+LINKCARD);
            newSocket.connect();
            if(stopped)return;
            listener.connected(this);
            newSocket.getOutputStream().write(REQUEST);
            newSocket.getOutputStream().flush();
            listener.event(this,"TX BLE_CONNECT_INFORMATION_REQUEST / 8 bytes");
            DataInputStream stream=new DataInputStream(newSocket.getInputStream());
            while(!stopped) {
                int start;
                do {start=stream.read();if(start<0)throw new EOFException();}while(start!=1);
                int length=stream.readInt();
                if(length<2||length>65536)throw new IOException("invalid frame length="+length);
                byte[] payload=new byte[length];
                try {
                    stream.readFully(payload);
                    if(stream.readUnsignedByte()!=4)throw new IOException("invalid frame terminator");
                    int command=((payload[0]&255)<<8)|(payload[1]&255);
                    if(command==RESPONSE) {
                        if(length!=22) {
                            listener.event(this,"RX connection information: unexpected length="+length+" (payload omitted)");
                        } else {
                            String id=new String(payload,2,14,StandardCharsets.US_ASCII).toUpperCase(Locale.ROOT);
                            if(id.matches("[0-9A-F]{14}")) {
                                listener.information(this,id,Arrays.copyOfRange(payload,2,22));
                            } else {
                                listener.event(this,"RX connection information: invalid identifier (payload omitted)");
                            }
                        }
                    } else {
                        listener.event(this,String.format(Locale.US,"RX command=0x%04X len=%d (payload omitted)",command,length));
                    }
                } finally {
                    // Parser buffer is erased; the explicit session copy is used only for authentication.
                    Arrays.fill(payload,(byte)0);
                }
            }
        } catch(Exception e) {
            end=e.getClass().getSimpleName()+": "+String.valueOf(e.getMessage());
        } finally {
            close();
            listener.ended(this,end);
        }
    }
    void close() {
        BluetoothSocket old;
        synchronized(this) {stopped=true;old=socket;socket=null;}
        if(old!=null)try{old.close();}catch(IOException ignored){}
    }
}
