package com.alroy.beatdrop;

/** No framework dependency on the Standard path. Only the embedded self-test hook changes this result. */
public final class XposedStatus {
    private XposedStatus() {}
    public static boolean isModuleLoaded() { return false; }
}
