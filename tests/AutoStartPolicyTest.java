package jp.waiasu.vehicleprobe;

public final class AutoStartPolicyTest {
    private static void check(boolean permitted,boolean remembered,boolean active,boolean stopping,AutoStartPolicy.Action expected){
        AutoStartPolicy.Action result=AutoStartPolicy.decide(permitted,remembered,active,stopping);
        if(result!=expected)throw new AssertionError("expected "+expected+" but got "+result);
    }
    public static void main(String[] args){
        if(!AutoStartPolicy.shouldArm(false,true,false,true))throw new AssertionError("fresh task must arm");
        if(AutoStartPolicy.shouldArm(true,true,false,true))throw new AssertionError("restored task must not arm");
        if(AutoStartPolicy.shouldArm(false,false,false,true))throw new AssertionError("non-root must not arm");
        if(AutoStartPolicy.shouldArm(false,true,true,true))throw new AssertionError("settings shortcut must not arm");
        if(AutoStartPolicy.shouldArm(false,true,false,false))throw new AssertionError("disabled option must not arm");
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
