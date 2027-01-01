package jp.waiasu.vehicleprobe;

public final class LogViewportTest {
    private static void check(long first,long last,long oldStart,long oldEnd,long start,long end,long floor){
        LogViewport v=LogViewport.open(first,last,oldStart,oldEnd);
        if(v.start!=start||v.end!=end||v.floor!=floor)throw new AssertionError("viewport: "+v.start+".."+v.end+", floor="+v.floor);
        if(v.start<v.floor||v.end>last||v.start>=v.end)throw new AssertionError("invalid bounds");
    }
    public static void main(String[] args){
        // First entry / return from main: latest ten minutes, even for a short history.
        check(1000000,1100000,0,0,500000,1100000,500000);
        check(1000000,2000000,0,0,1400000,2000000,1000000);
        // Keep absolute window after appending new records or changing displayed items.
        check(1000000,2100000,1700000,1725000,1700000,1725000,1000000);
        check(1000000,2100000,1400000,2000000,1400000,2000000,1000000);
        // Preserve the original empty lead-in while any relevant data remains.
        check(1000000,1500000,500000,1100000,500000,1100000,500000);
        // Preserve a deliberately selected blank part of the permitted initial padding.
        check(1000000,1100000,700000,720000,700000,720000,500000);
        // Expired/invalid windows return to the standard newest-ten-minute view.
        check(1900000,3000000,1700000,1725000,2400000,3000000,1900000);
        check(1000000,2000000,2050000,2060000,1400000,2000000,1000000);
        check(1000000,2000000,1800000,1700000,1400000,2000000,1000000);
        System.out.println("LogViewportTest PASS");
    }
}
