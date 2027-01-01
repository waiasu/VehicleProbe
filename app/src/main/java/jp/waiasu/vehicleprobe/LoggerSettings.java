package jp.waiasu.vehicleprobe;

final class LoggerSettings {
    static final double[] DEFAULT_LOW={0,0,0,-30,0,8,0,0,0,-20,-20,0,80,-25,0,0,-25,-25,0};
    static final double[] DEFAULT_HIGH={10000,160,20,60,100,16,5,100,1,120,80,110,110,25,16,100,25,25,100000};
    static final int[] COLORS={0xff7ce4c6,0xff68a8ff,0xffffbb66,0xffc5a3ff,0xfff78da7,0xfff6da75,
        0xff7ed3fe,0xffa5e56f,0xffff995b,0xffff7777,0xff72d9de,0xffe8b6ff,0xffbcbfcb,0xfff1a5d0,
        0xffe0e0e0,0xffb8cc67,0xfffd8a66,0xffa59bff,0xff9bd7ac};
    final boolean[] selected=new boolean[MonitorValues.LABELS.length];
    final double[] low=DEFAULT_LOW.clone(),high=DEFAULT_HIGH.clone();
    LoggerSettings(){selected[0]=selected[1]=true;}
    static boolean valid(double low,double high){return Double.isFinite(low)&&Double.isFinite(high)&&high>low&&Double.isFinite(high-low);}
    static double normalize(double value,double low,double high){return Math.max(0,Math.min(1,(value-low)/(high-low)));}
}
