package com.alroy.beatdrop;
public final class CameraEventLeaseTest {
    private static void check(boolean v) { if (!v) throw new AssertionError(); }
    public static void main(String... args) {
        CameraEventLease<String> gate = new CameraEventLease<>();
        String[] camera = {"camera"};
        check(CameraEventLease.allowedCaller("camera","camera",100,100,200,true,camera));
        check(!CameraEventLease.allowedCaller("camera","other",100,100,200,true,camera));
        check(!CameraEventLease.allowedCaller("camera","camera",101,100,200,true,camera));
        check(!CameraEventLease.allowedCaller("camera","camera",100,100,100,true,camera));
        check(!CameraEventLease.allowedCaller("camera","camera",100,100,200,false,camera));
        check(!CameraEventLease.allowedCaller("camera","camera",100,100,200,true,new String[]{"camera","other"}));
        check(CameraEventLease.ownsStop("a","a","a",true));
        check(!CameraEventLease.ownsStop("first","first",null,true));
        check(!CameraEventLease.ownsStop("older","newer","newer",true));
        check(!gate.issue("a", null, 1, "start"));
        check(gate.issue("a", "consent1", 1, "start"));
        check(!gate.issue("b", "consent1", 2, "start"));
        check(gate.claim("wrong", "consent1", 3) == null);
        check("start".equals(gate.claim("a", "consent1", 3)));
        check(gate.claim("a", "consent1", 4) == null);
        check(gate.issue("b", "consent1", 5, "start"));
        check(gate.claim("b", "new-consent", 6) == null);
        check(gate.claim("b", "consent1", 6) == null);
        check(gate.issue("c", "consent1", 7, "start"));
        check(gate.claim("c", "consent1", 10007) == null);
        check(gate.issue("d", "consent1", 8, "stop"));
        gate.clear();
        check(gate.claim("d", "consent1", 9) == null);
        System.out.println("PASS bounded one-shot/replay/revocation/expiry");
    }
}
