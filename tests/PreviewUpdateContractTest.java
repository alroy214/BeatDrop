package com.alroy.beatdrop;

final class PreviewUpdateContractTest {
    private static void expect(boolean value) {
        if (!value) throw new AssertionError("Preview contract");
    }
    private static void reject(Runnable call) {
        try { call.run(); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Invalid Preview contract accepted");
    }
    public static void main(String[] args) {
        int run = PreviewUpdateContract.run("preview-397");
        expect(run == 397);
        expect(PreviewUpdateContract.version(run) == 100397);
        expect(PreviewUpdateContract.versionName(run).equals("0.1.0-preview-397"));
        expect(PreviewUpdateContract.apkName(run).equals("BeatDrop.Preview.397.apk"));
        expect(PreviewUpdateContract.url(run, "SHA256SUMS").endsWith("/preview-397/SHA256SUMS"));
        for (String invalid : new String[]{"v1", "Preview-397", "preview-0397", "preview-0", "preview-1/2",
                "preview-999999999999", "preview-397-extra", "../preview-397"})
            expect(PreviewUpdateContract.run(invalid) == -1);
        String line = "A".repeat(64) + "  BeatDrop.Preview.397.apk";
        expect(PreviewUpdateContract.checksum(line + "\n", run).equals("a".repeat(64)));
        expect(PreviewUpdateContract.checksum(line + "\r\n", run).equals("a".repeat(64)));
        reject(() -> PreviewUpdateContract.checksum(line + "\n" + line, run));
        reject(() -> PreviewUpdateContract.checksum(line.replace("397", "398"), run));
        reject(() -> PreviewUpdateContract.checksum(line.substring(1), run));
        reject(() -> PreviewUpdateContract.url(run, "../BeatDrop.Preview.397.apk"));
        expect(PreviewUpdateContract.rootInstallCommand(
                "/data/user/0/com.alroy.beatdrop.preview/cache/verified-preview/preview-1.apk")
                .equals("pm install -r '/data/user/0/com.alroy.beatdrop.preview/cache/verified-preview/preview-1.apk'"));
        for (String invalid : new String[] {"relative.apk", "/tmp/a b.apk", "/tmp/a';reboot.apk",
                "/tmp/../etc/x.apk", "/tmp/x.zip", ""})
            reject(() -> PreviewUpdateContract.rootInstallCommand(invalid));
        for (int flags = 0; flags < 32; flags++) {
            boolean allowed = PreviewUpdateContract.shouldCheckAutomatically(
                    (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0,
                    (flags & 8) != 0, (flags & 16) != 0);
            expect(allowed == (flags == 31));
        }
        // Lifecycle/permission/network loss followed by a genuinely eligible regain.
        boolean previous = false;
        int checks = 0;
        for (boolean eligible : new boolean[]{false, false, true, true, false, false, true, true}) {
            if (PreviewUpdateContract.opensAutomaticWindow(previous, eligible)) checks++;
            previous = eligible;
        }
        expect(checks == 2);
        System.out.println("PASS: exact Preview verification, manual install and passive eligibility transition contract");
    }
}
