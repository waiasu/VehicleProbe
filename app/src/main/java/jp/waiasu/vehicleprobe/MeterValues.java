package jp.waiasu.vehicleprobe;

import java.util.Locale;

/** Read-only, fresh sample for the fixed meter layout. Same conversions as the main monitor. */
final class MeterValues {
    static final double RPM_MAX=10000.0,TPS_MAX=100.0;
    // Provisional XMAX redline for display only; not an ECU limit.
    static final double RPM_REDLINE=8400.0;
    static final MeterValues EMPTY=from(null,null,false,false);
    final double rpm,tps,water,voltage,odo,map,ignition,injection,loop;
    final double isc,tpsVoltage,barometric,load,stft,oxygenVoltage,ltft,fuelTrim;
    final boolean id1Fresh,odoFresh;

    static MeterValues from(byte[] id1,byte[] id72,boolean id1Fresh,boolean odoFresh){
        return new MeterValues(id1Fresh?id1:null,odoFresh?id72:null,id1Fresh,odoFresh);
    }
    private MeterValues(byte[] id1,byte[] id72,boolean fresh1,boolean fresh72){
        id1Fresh=fresh1&&id1!=null&&id1.length==33;
        odoFresh=fresh72&&id72!=null&&id72.length==4;
        rpm=MonitorValues.numeric(0,id1,id72);
        tps=MonitorValues.numeric(7,id1,id72);
        water=MonitorValues.numeric(9,id1,id72);
        voltage=MonitorValues.numeric(5,id1,id72);
        odo=MonitorValues.numeric(MonitorValues.ODO,id1,id72);
        map=MonitorValues.numeric(11,id1,id72);
        ignition=MonitorValues.numeric(3,id1,id72);
        injection=MonitorValues.numeric(2,id1,id72);
        loop=MonitorValues.numeric(14,id1,id72);
        isc=MonitorValues.numeric(4,id1,id72);
        tpsVoltage=MonitorValues.numeric(6,id1,id72);
        barometric=MonitorValues.numeric(12,id1,id72);
        load=MonitorValues.numeric(15,id1,id72);
        stft=MonitorValues.numeric(16,id1,id72);
        oxygenVoltage=MonitorValues.numeric(8,id1,id72);
        ltft=MonitorValues.numeric(17,id1,id72);
        fuelTrim=MonitorValues.numeric(13,id1,id72);
    }
    static float fraction(double value,double max){
        if(!Double.isFinite(value))return 0f;
        return (float)Math.max(0,Math.min(1,value/max));
    }
    static boolean inRedline(double rpm){
        return Double.isFinite(rpm)&&rpm>=RPM_REDLINE;
    }
    static String format(double value,int decimals,boolean grouping){
        if(!Double.isFinite(value))return "—";
        return String.format(Locale.US,"%"+(grouping?",":"")+"."+decimals+"f",value);
    }
    static String signed(double value){return Double.isFinite(value)?String.format(Locale.US,"%+.2f",value):"—";}
    static String loopText(double value){
        if(!Double.isFinite(value))return "—";
        switch((int)value){
            case 0:return "停止";
            case 1:return "OL";
            case 2:return "CL";
            case 4:return "OL-Drive";
            case 8:return "OL-Fault";
            case 16:return "CL-Fault";
            default:return "不明 ("+(int)value+")";
        }
    }
    boolean same(MeterValues v){
        return id1Fresh==v.id1Fresh&&odoFresh==v.odoFresh
            &&eq(rpm,v.rpm)&&eq(tps,v.tps)&&eq(water,v.water)&&eq(voltage,v.voltage)
            &&eq(odo,v.odo)&&eq(map,v.map)&&eq(ignition,v.ignition)&&eq(injection,v.injection)&&eq(loop,v.loop)
            &&eq(isc,v.isc)&&eq(tpsVoltage,v.tpsVoltage)&&eq(barometric,v.barometric)&&eq(load,v.load)
            &&eq(stft,v.stft)&&eq(oxygenVoltage,v.oxygenVoltage)&&eq(ltft,v.ltft)&&eq(fuelTrim,v.fuelTrim);
    }
    private static boolean eq(double a,double b){return Double.compare(a,b)==0;}
}
