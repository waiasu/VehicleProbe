package jp.waiasu.vehicleprobe;

/** Bounded hex formatting for diagnostics. */
final class RecordValues {
    static String hex(byte[] b){
        StringBuilder s=new StringBuilder();int n=Math.min(b.length,256);
        final char[] digits="0123456789ABCDEF".toCharArray();
        for(int i=0;i<n;i++){if(i>0)s.append(' ');int v=b[i]&255;s.append(digits[v>>>4]).append(digits[v&15]);}
        if(b.length>n)s.append(" …");return s.toString();
    }
}
