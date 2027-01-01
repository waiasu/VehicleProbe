package jp.waiasu.vehicleprobe;
import java.util.*;
import java.nio.charset.StandardCharsets;
public final class AuthFlowTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static final class Fake implements LinkCardAuth.Host {
        UUID lastWrite,lastRead;
        byte[] lastBytes;
        int writes;
        Boolean result;
        @Override public boolean read(UUID u){lastRead=u;return true;}
        @Override public boolean write(UUID u,byte[] b){lastWrite=u;lastBytes=b.clone();writes++;return true;}
        @Override public void event(String m){check(!m.contains("123456"));}
        @Override public void finished(boolean ok,String m){check(result==null);result=ok;}
        void expect(UUID u,int length){check(lastWrite.equals(u)&&lastBytes.length==length);}
    }
    private static LinkCardAuth start(Fake f,int mtu){
        byte[] synthetic="00000000000000123456".getBytes(StandardCharsets.US_ASCII);
        LinkCardAuth a=new LinkCardAuth(f,synthetic,mtu);
        a.start();f.expect(LinkCardAuth.COMMAND,7);
        a.onWrite(LinkCardAuth.COMMAND,0);check(f.lastRead.equals(LinkCardAuth.STATUS));
        a.onRead(LinkCardAuth.STATUS,new byte[]{0,0},0);f.expect(LinkCardAuth.CONTROL,4);
        check(f.lastBytes[3]==22);return a;
    }
    public static void main(String[] args){
        Fake f=new Fake(); LinkCardAuth a=start(f,23);
        a.onNotify(LinkCardAuth.STATUS,new byte[]{1,2});
        check(f.writes==2);a.onWrite(LinkCardAuth.CONTROL,0);f.expect(LinkCardAuth.DATA,20);
        check(f.lastBytes[1]==0&&f.lastBytes[3]==0);
        a.onWrite(LinkCardAuth.DATA,0);
        a.onRead(LinkCardAuth.STATUS,new byte[]{1,2},0);f.expect(LinkCardAuth.DATA,10);
        check(f.lastBytes[3]==16);
        a.onNotify(LinkCardAuth.RESPONSE,new byte[]{1,2,1});
        a.onNotify(LinkCardAuth.STATUS,new byte[]{0,0});
        check(f.result==null);a.onWrite(LinkCardAuth.DATA,0);check(Boolean.TRUE.equals(f.result));
        Fake g=new Fake();LinkCardAuth b=start(g,247);
        b.onWrite(LinkCardAuth.CONTROL,0);b.onNotify(LinkCardAuth.STATUS,new byte[]{1,2});g.expect(LinkCardAuth.DATA,26);
        b.onWrite(LinkCardAuth.DATA,0);b.onNotify(LinkCardAuth.STATUS,new byte[]{0,0});
        b.onNotify(LinkCardAuth.RESPONSE,new byte[]{1,2,0});check(Boolean.FALSE.equals(g.result));
        Fake h=new Fake();LinkCardAuth c=start(h,23);c.timeout();check(Boolean.FALSE.equals(h.result));
        System.out.println("Auth state machine tests passed (fragmented, single packet, out-of-order notification, rejection, timeout).");
    }
}
