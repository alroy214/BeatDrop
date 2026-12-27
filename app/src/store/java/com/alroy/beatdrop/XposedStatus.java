package com.alroy.beatdrop;

/** Store build: there is no module, so this is always false. */
public final class XposedStatus {
    private XposedStatus() {}
    public static boolean isModuleLoaded() { return false; }
}
