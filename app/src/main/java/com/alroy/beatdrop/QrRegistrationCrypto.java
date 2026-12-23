package com.alroy.beatdrop;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Per-QR registration encryption (#6). BeatDrop generates a P-256 key pair
 * for each server QR and registers only the public key with the resolver.
 * The recipient page encrypts {channel, identifier, consent} to that key
 * (ECDH + HKDF-SHA256 + AES-256-GCM, token as salt and AAD); the resolver
 * stores ciphertext it cannot read, and only this device can decrypt.
 * The private key stays in app-private preferences next to the owner
 * capability. Pure Java so the fast gate can test it without Android.
 */
final class QrRegistrationCrypto {
    private static final byte[] INFO = "beatdrop-registration-v1".getBytes(StandardCharsets.UTF_8);
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    record KeyMaterial(String publicKey, String privateKey) {}

    private QrRegistrationCrypto() {}

    static KeyMaterial generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            KeyPair pair = generator.generateKeyPair();
            return new KeyMaterial(
                    ENCODER.encodeToString(pair.getPublic().getEncoded()),
                    ENCODER.encodeToString(pair.getPrivate().getEncoded()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot create QR registration key", e);
        }
    }

    static boolean isPublicKey(String value) {
        try {
            byte[] raw = DECODER.decode(value);
            return raw.length == 91 && ENCODER.encodeToString(raw).equals(value);
        } catch (IllegalArgumentException | NullPointerException e) {
            return false;
        }
    }

    /** Decrypts one registration; throws on any tampering or wrong token. */
    static String decrypt(String privateKey, String token, String ephemeralKey,
            String iv, String ciphertext) {
        try {
            KeyFactory factory = KeyFactory.getInstance("EC");
            PrivateKey owner = factory.generatePrivate(
                    new PKCS8EncodedKeySpec(DECODER.decode(privateKey)));
            PublicKey ephemeral = factory.generatePublic(
                    new X509EncodedKeySpec(DECODER.decode(ephemeralKey)));
            KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
            agreement.init(owner);
            agreement.doPhase(ephemeral, true);
            byte[] shared = agreement.generateSecret();
            byte[] aesKey = hkdf(shared, token.getBytes(StandardCharsets.UTF_8), INFO, 32);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(aesKey, "AES"),
                    new GCMParameterSpec(128, DECODER.decode(iv)));
            cipher.updateAAD(token.getBytes(StandardCharsets.UTF_8));
            return new String(cipher.doFinal(DECODER.decode(ciphertext)), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Cannot decrypt QR registration", e);
        }
    }

    /** RFC 5869 HKDF with SHA-256; Android's HKDF needs API 33, minSdk is 26. */
    private static byte[] hkdf(byte[] ikm, byte[] salt, byte[] info, int length)
            throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(salt, "HmacSHA256"));
        byte[] prk = mac.doFinal(ikm);
        byte[] okm = new byte[length];
        byte[] block = new byte[0];
        int done = 0;
        for (int counter = 1; done < length; counter++) {
            mac.init(new SecretKeySpec(prk, "HmacSHA256"));
            mac.update(block);
            mac.update(info);
            mac.update((byte) counter);
            block = mac.doFinal();
            int take = Math.min(block.length, length - done);
            System.arraycopy(block, 0, okm, done, take);
            done += take;
        }
        return okm;
    }
}
