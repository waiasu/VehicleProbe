package jp.waiasu.vehicleprobe;
import java.io.*;
import java.nio.file.Files;
import java.util.Arrays;
final class SegmentRingTest {
    static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        File dir=Files.createTempDirectory("vprobe-ring-").toFile();
        try{
            byte[] bytes=new byte[25];Arrays.fill(bytes,(byte)9);
            File old=new File(dir,"session-old-0.txt");try(FileOutputStream o=new FileOutputStream(old)){o.write(bytes);}old.setLastModified(1);
            SegmentRing ring=new SegmentRing(dir,"session-new",32,64);
            ring.append(bytes);ring.append(bytes);
            check(!old.exists());check(ring.files().length==2);
            ring.append(bytes);check(ring.files().length==2);
            long sum=0;for(File f:ring.files()){check(f.length()<=32);sum+=f.length();}check(sum<=64);
            SegmentRing next=new SegmentRing(dir,"session-next",32,64);next.append(bytes);
            sum=0;for(File f:next.files())sum+=f.length();check(sum<=64);
            System.out.println("SegmentRingTest PASS");
        }finally{for(File f:dir.listFiles())f.delete();dir.delete();}
    }
}
