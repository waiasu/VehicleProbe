package jp.waiasu.vehicleprobe;

import java.util.Locale;

/** Read-only display for the 19 selected values. Raw bytes remain in the diagnostic log. */
final class MonitorValues {
    static final String[] LABELS={
        "エンジン回転数","車速","燃料噴射時間","点火時期","ISC開度","バッテリー電圧",
        "TPS電圧","相対スロットル開度","O2センサー電圧","冷却水温","吸入空気温度",
        "吸気管圧力","大気圧","総合燃料補正率","燃料システム状態","エンジン負荷率",
        "短期燃料補正（STFT）","長期燃料補正（LTFT）","積算走行距離"
    };
    static final String[] UNITS={"rpm","km/h","ms","°","%","V","V","%","V","℃","℃","kPa","kPa","%","","%","%","%","km"};
    private static final int[] OFF={0,2,3,4,5,6,7,8,11,14,15,16,18,22,26,27,29,30};
    static final int ODO=18;
    private static int u(byte[] b,int i){return b[i]&255;}
    private static String fmt(double x,int d){return String.format(Locale.US,"%."+d+"f",x);}
    private static String signed(double x){return String.format(Locale.US,"%+.2f",x);}
    // Same conversion for live text and binary log graphs. NaN = no valid sample.
    static double numeric(int n,byte[] id1,byte[] id72){
        if(n==ODO){
            if(id72==null||id72.length!=4)return Double.NaN;
            long raw=0; for(byte b:id72)raw=raw*256+(b&255);
            return raw==0xffffffffL?Double.NaN:raw/10.0;
        }
        if(n<0||n>=OFF.length||id1==null||id1.length!=33)return Double.NaN;
        int x=u(id1,OFF[n]);
        if(n==0)return x==255&&u(id1,1)==255?Double.NaN:x*256+u(id1,1);
        if(x==255)return Double.NaN;
        switch(n){
            case 1:case 14:return x;
            case 2:case 4:return x*0.5;
            case 3:case 9:case 10:return x-30;
            case 5:return x*18.75/256;
            case 6:case 8:return x*5.0/256;
            case 7:return x*125.0/256;
            case 11:case 12:return x*127.0/256;
            case 13:return (x-128)*100.0/256;
            case 15:return x*100.0/255;
            case 16:case 17:return (x-128)*100.0/128;
            default:return Double.NaN;
        }
    }
    static String value(int n,byte[] id1,byte[] id72){
        double x=numeric(n,id1,id72);
        if(Double.isNaN(x))return "—";
        switch(n){
            case 0:case 1:case 3:case 9:case 10:return Integer.toString((int)x);
            case 2:case 4:case 7:case 11:case 12:case 15:case ODO:return fmt(x,1);
            case 5:return fmt(x,2);
            case 6:case 8:return fmt(x,3);
            case 13:case 16:case 17:return signed(x);
            case 14:switch((int)x){
                case 0:return "停止 (0)";case 1:return "OL (1)";case 2:return "CL (2)";
                case 4:return "OL-Drive (4)";case 8:return "OL-Fault (8)";case 16:return "CL-Fault (16)";
                default:return "不明 ("+(int)x+")";
            }
            default:return "—";
        }
    }
}
