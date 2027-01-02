package com.alroy.beatdrop;

import java.util.Map;

/** The Firebase product user is unrelated to QR anonymous auth and Drive access. */
final class ProductAccountIdentityProof {
    static final String PACKAGE = "com.alroy.beatdrop.preview";
    static final String PROJECT = "beatdrop-preview";
    static final String ANDROID_APP = "1:879802915798:android:31daa9f504e33b08e3e277";
    static final String SENDER = "879802915798";
    private static final String SHA1 = "e5b1c2c1b5d8bbee1275bf9072096742cd5d4964";
    private static final String SHA256 =
            "5720fbe8b8c52345f1cdcf1f05425849c270e0dad5c98d23184b91329607fc7c";

    private ProductAccountIdentityProof() { }

    static boolean installed(String packageName, String sha1, String sha256) {
        return PACKAGE.equals(packageName) && SHA1.equals(sha1) && SHA256.equals(sha256);
    }

    static boolean matches(String uid, Map<String, ?> claims) {
        if (uid == null || uid.isEmpty() || claims == null) return false;
        Object firebase = claims.get("firebase");
        return PROJECT.equals(claims.get("aud"))
                && ("https://securetoken.google.com/" + PROJECT).equals(claims.get("iss"))
                && uid.equals(claims.get("sub"))
                && firebase instanceof Map<?, ?> provider
                && "google.com".equals(provider.get("sign_in_provider"));
    }
}
