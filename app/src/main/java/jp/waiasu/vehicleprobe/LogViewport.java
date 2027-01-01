package jp.waiasu.vehicleprobe;

/** Initial time viewport for one graph opening. All times are epoch milliseconds. */
final class LogViewport {
    static final long DEFAULT_SPAN=600000;
    final long floor,start,end;
    private LogViewport(long floor,long start,long end){this.floor=floor;this.start=start;this.end=end;}
    static LogViewport open(long first,long last,long previousStart,long previousEnd){
        long floor=Math.min(first,last-DEFAULT_SPAN);
        // Keep exactly the same absolute time window, not an offset from the newest record.
        // Preserve a previously visible empty lead-in as well if its data is still retained.
        if(previousEnd>previousStart && previousEnd<=last &&
                (previousStart>=floor || previousEnd>=first)){
            return new LogViewport(Math.min(floor,previousStart),previousStart,previousEnd);
        }
        return new LogViewport(floor,last-DEFAULT_SPAN,last);
    }
}
