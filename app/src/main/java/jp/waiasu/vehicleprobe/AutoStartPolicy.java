package jp.waiasu.vehicleprobe;

/** One-shot startup decision, evaluated only by a freshly created task root. */
final class AutoStartPolicy {
    enum Action { NONE, SHOW_METER, START_AND_SHOW_METER }
    private AutoStartPolicy(){}
    static boolean shouldArm(boolean restored,boolean root,boolean settingsShortcut,boolean enabled){
        return enabled&&!restored&&root&&!settingsShortcut;
    }
    static Action decide(boolean permitted,boolean remembered,boolean active,boolean stopping){
        if(!permitted||!remembered||stopping)return Action.NONE;
        return active?Action.SHOW_METER:Action.START_AND_SHOW_METER;
    }
}
