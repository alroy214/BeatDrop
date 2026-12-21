package com.alroy.beatdrop;

import java.io.ByteArrayInputStream;

public final class PreviewUpdateGateTest {
    private static void check(boolean result) {
        if (!result) throw new AssertionError("Preview acceptance failed");
    }

    public static void main(String[] args) throws Exception {
        String pkg = PreviewUpdateGate.PACKAGE;
        String cert = PreviewUpdateGate.SIGNER;
        check(PreviewUpdateGate.eligible(pkg, 100400, cert, pkg, 100401, cert, 100401));
        check(!PreviewUpdateGate.eligible(pkg, 100400, cert, pkg, 100400, cert, 100400));
        check(!PreviewUpdateGate.eligible(pkg, 100400, cert, pkg, 100399, cert, 100399));
        check(!PreviewUpdateGate.eligible(pkg, 100400, cert, "com.alroy.beatdrop", 100401, cert, 100401));
        check(!PreviewUpdateGate.eligible(pkg, 100400, "debug", pkg, 100401, cert, 100401));
        check(!PreviewUpdateGate.eligible(pkg, 100400, cert, pkg, 100401, "debug", 100401));
        check(!PreviewUpdateGate.eligible(pkg, 100400, cert, pkg, 100401, cert, 100402));
        byte[] sample = {97, 98, 99};
        String hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        check(PreviewUpdateGate.matchesDownloadedBytes(new ByteArrayInputStream(sample), 3, hash));
        check(!PreviewUpdateGate.matchesDownloadedBytes(new ByteArrayInputStream(sample), 2, hash));
        check(!PreviewUpdateGate.matchesDownloadedBytes(new ByteArrayInputStream(sample), 4, hash));
        check(!PreviewUpdateGate.matchesDownloadedBytes(new ByteArrayInputStream(sample), 3, "0".repeat(64)));
        check(!PreviewUpdateGate.matchesDownloadedBytes(new ByteArrayInputStream(sample), PreviewUpdateGate.MAX_BYTES + 1, hash));
        System.out.println("12 synthetic Preview update checks passed");
    }
}
