package jp.waiasu.vehicleprobe;

import java.util.Arrays;

public class MeterValuesTest {
    private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static void close(double expected,double actual){require(Math.abs(expected-actual)<0.000001,expected+" != "+actual);}
    public static void main(String[] args){
        byte[] id1=new byte[33];Arrays.fill(id1,(byte)255);
        id1[0]=0x15;id1[1]=0x18; // 5400 rpm
        id1[3]=7;id1[4]=58;id1[6]=(byte)194;id1[8]=38;
        id1[14]=116;id1[16]=(byte)166;id1[26]=2;
        id1[5]=20;id1[7]=64;id1[11]=40;id1[18]=(byte)204;id1[27]=51;
        id1[29]=(byte)132;id1[30]=124;id1[22]=(byte)130;
        byte[] id72={0,1,(byte)0xe2,0x40}; // 123456 / 10 km
        MeterValues v=MeterValues.from(id1,id72,true,true);
        close(5400,v.rpm);close(3.5,v.injection);close(28,v.ignition);
        close(194*18.75/256,v.voltage);close(38*125.0/256,v.tps);
        close(86,v.water);close(166*127.0/256,v.map);close(12345.6,v.odo);
        close(10,v.isc);close(1.25,v.tpsVoltage);close(204*127.0/256,v.barometric);
        close(20,v.load);close(3.125,v.stft);close(40*5.0/256,v.oxygenVoltage);
        close(-3.125,v.ltft);close(2*100.0/256,v.fuelTrim);
        require("+3.13".equals(MeterValues.signed(v.stft)),"signed trim");
        require(v.id1Fresh&&v.odoFresh,"both fresh");
        require("CL".equals(MeterValues.loopText(v.loop)),"CL");
        require("OL-Drive".equals(MeterValues.loopText(4)),"OL-Drive");
        require("CL-Fault".equals(MeterValues.loopText(16)),"CL-Fault");
        require("不明 (7)".equals(MeterValues.loopText(7)),"unknown state");
        require("12,345.6".equals(MeterValues.format(v.odo,1,true)),"ODO display");
        require("5,400".equals(MeterValues.format(v.rpm,0,true)),"RPM display");
        require("—".equals(MeterValues.format(Double.NaN,1,false)),"missing display");
        close(0.54,MeterValues.fraction(v.rpm,MeterValues.RPM_MAX));
        close(1,MeterValues.fraction(120,MeterValues.TPS_MAX));
        close(0,MeterValues.fraction(-1,MeterValues.TPS_MAX));
        close(0,MeterValues.fraction(Double.NaN,MeterValues.RPM_MAX));
        close(0.84,MeterValues.fraction(MeterValues.RPM_REDLINE,MeterValues.RPM_MAX));
        require(!MeterValues.inRedline(8399),"below redline");
        require(MeterValues.inRedline(8400),"at redline");
        require(MeterValues.inRedline(8650),"above redline");
        require(!MeterValues.inRedline(Double.NaN)&&!MeterValues.inRedline(Double.POSITIVE_INFINITY),"invalid RPM not red");
        MeterValues no1=MeterValues.from(id1,id72,false,true);
        require(Double.isNaN(no1.rpm)&&Double.isNaN(no1.loop)&&!no1.id1Fresh,"ID1 stale");
        close(12345.6,no1.odo);
        MeterValues no72=MeterValues.from(id1,id72,true,false);
        require(Double.isNaN(no72.odo)&&!no72.odoFresh,"ODO stale");
        close(5400,no72.rpm);
        require(MeterValues.EMPTY.same(MeterValues.from(id1,id72,false,false)),"unchanged empty");
        require(v.same(MeterValues.from(id1.clone(),id72.clone(),true,true)),"unchanged fresh");
        require(!v.same(no1),"changed");
        byte[] changed=id1.clone();changed[29]=(byte)133;
        require(!v.same(MeterValues.from(changed,id72,true,true)),"page 3 updates independently");
        id1[26]=(byte)255;require(Double.isNaN(MeterValues.from(id1,id72,true,true).loop),"missing field");
        System.out.println("MeterValuesTest passed");
    }
}
