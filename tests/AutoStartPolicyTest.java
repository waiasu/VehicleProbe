package jp.waiasu.vehicleprobe;

public final class AutoStartPolicyTest {
    private static void check(boolean permitted,boolean remembered,boolean active,boolean stopping,AutoStartPolicy.Action expected){
        AutoStartPolicy.Action result=AutoStartPolicy.decide(permitted,remembered,active,stopping);
        if(result!=expected)throw new AssertionError("expected "+expected+" but got "+result);
    }
    public static void main(String[] args){
        check(true,true,false,false,AutoStartPolicy.Action.START_AND_SHOW_METER);
        check(true,true,true,false,AutoStartPolicy.Action.SHOW_METER);
        check(true,true,true,true,AutoStartPolicy.Action.NONE);
        check(true,true,false,true,AutoStartPolicy.Action.NONE);
        check(false,true,false,false,AutoStartPolicy.Action.NONE);
        check(false,true,true,false,AutoStartPolicy.Action.NONE);
        check(true,false,false,false,AutoStartPolicy.Action.NONE);
        check(true,false,true,false,AutoStartPolicy.Action.NONE);
        System.out.println("AutoStartPolicyTest passed");
    }
}
