package jp.waiasu.vehicleprobe;

import java.io.*;
import java.util.*;

/** Disk ring over all previous session segments; never removes the file being written. */
final class SegmentRing {
    private final File dir;
    private final String prefix;
    private final long segmentLimit,totalLimit;
    private int segment;
    private long used;
    SegmentRing(File dir,String prefix,long segmentLimit,long totalLimit)throws IOException{
        this.dir=dir;this.prefix=prefix;this.segmentLimit=segmentLimit;this.totalLimit=totalLimit;
        if(segmentLimit<=0||totalLimit<segmentLimit)throw new IllegalArgumentException();
        if(!dir.exists()&&!dir.mkdirs())throw new IOException("Cannot create log directory");
        for(File f:files())used+=f.length();
        while(path().exists())segment++;
        trim(null);
    }
    File path(){return new File(dir,prefix+"-"+segment+".txt");}
    File[] files(){
        File[] files=dir.listFiles((d,n)->n.startsWith("session-")&&n.endsWith(".txt"));
        if(files==null)return new File[0];
        Arrays.sort(files,Comparator.comparingLong(File::lastModified).thenComparing(File::getName));
        return files;
    }
    void append(byte[] line)throws IOException{
        if(line.length>segmentLimit)throw new IOException("Log line too long");
        if(path().length()+line.length>segmentLimit)segment++;
        File file=path();
        try(FileOutputStream out=new FileOutputStream(file,true)){out.write(line);}
        used+=line.length;trim(file);
    }
    private void trim(File active)throws IOException{
        if(used<=totalLimit)return;
        for(File f:files()){
            if(f.equals(active))continue;
            long size=f.length();
            if(!f.delete())throw new IOException("Unable to rotate old log");
            used-=size;
            if(used<=totalLimit)return;
        }
    }
}
