package com.alroy.beatdrop;

import java.util.Map;

public final class ProductAccountIdentityProofTest {
    public static void main(String[] args) {
        String sha1 = "e5b1c2c1b5d8bbee1275bf9072096742cd5d4964";
        String sha256 = "5720fbe8b8c52345f1cdcf1f05425849c270e0dad5c98d23184b91329607fc7c";
        check(ProductAccountIdentityProof.installed("com.alroy.beatdrop.preview", sha1, sha256));
        check(!ProductAccountIdentityProof.installed("com.alroy.beatdrop", sha1, sha256));
        check(!ProductAccountIdentityProof.installed("com.alroy.beatdrop.preview", sha1, "wrong"));
        check(!ProductAccountIdentityProof.installed("com.alroy.beatdrop.preview", "wrong", sha256));
        Map<String,Object> claims = Map.of("aud", "beatdrop-preview",
                "iss", "https://securetoken.google.com/beatdrop-preview",
                "sub", "synthetic-owner", "firebase", Map.of("sign_in_provider", "google.com"));
        check(ProductAccountIdentityProof.matches("synthetic-owner", claims));
        check(!ProductAccountIdentityProof.matches("other", claims));
        check(!ProductAccountIdentityProof.matches("synthetic-owner", Map.of("aud", "beatdrop-qr",
                "iss", "https://securetoken.google.com/beatdrop-qr",
                "sub", "synthetic-owner", "firebase", Map.of("sign_in_provider", "google.com"))));
        check(!ProductAccountIdentityProof.matches("synthetic-owner", Map.of("aud", "beatdrop-preview",
                "iss", "https://securetoken.google.com/beatdrop-preview",
                "sub", "synthetic-owner", "firebase", Map.of("sign_in_provider", "anonymous"))));
        check(!ProductAccountIdentityProof.matches("synthetic-owner", null));
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Product account identity isolation failed");
    }
}
