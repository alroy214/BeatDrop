package com.alroy.beatdrop;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Shared acceptance gate for a future app-owned Preview download. No network or install side effects. */
final class PreviewUpdateGate {
    static final String PACKAGE = "com.alroy.beatdrop.preview";
    static final String SIGNER = "5720fbe8b8c52345f1cdcf1f05425849c270e0dad5c98d23184b91329607fc7c";
    static final long MAX_BYTES = 25L * 1024 * 1024;

    static boolean eligible(String installedPackage, long installedVersion, String installedSigner,
                            String archivePackage, long archiveVersion, String archiveSigner,
                            long declaredVersion) {
        return PACKAGE.equals(installedPackage) && PACKAGE.equals(archivePackage)
                && SIGNER.equals(installedSigner) && SIGNER.equals(archiveSigner)
                && installedVersion > 100000 && archiveVersion > installedVersion
                && archiveVersion == declaredVersion && declaredVersion <= Integer.MAX_VALUE;
    }

    static boolean matchesDownloadedBytes(InputStream bytes, long declaredSize, String declaredSha256)
            throws IOException {
        if (declaredSize <= 0 || declaredSize > MAX_BYTES || declaredSha256 == null
                || !declaredSha256.matches("[0-9a-f]{64}")) return false;
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        byte[] buffer = new byte[16384];
        long count = 0;
        int got;
        while ((got = bytes.read(buffer)) != -1) {
            if (got == 0 || count + got > declaredSize) return false;
            count += got;
            digest.update(buffer, 0, got);
        }
        return count == declaredSize && MessageDigest.isEqual(digest.digest(), decode(declaredSha256));
    }

    private static byte[] decode(String hex) {
        byte[] bytes = new byte[32];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return bytes;
    }

    private PreviewUpdateGate() {}
}
