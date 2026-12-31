package com.alroy.beatdrop;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Encrypted, private no-backup account/queue state; separate from per-video journal. */
final class DriveSyncQueueStore implements DriveSyncQueue.Store {
    private static final String KEY = "beatdrop.drive.sync-queue.v1";
    private static final byte[] BINDING = KEY.getBytes(StandardCharsets.US_ASCII);
    private static final int IV_BYTES = 12;
    private static final int TAG_BYTES = 16;
    private static final int MAX_ENVELOPE = DriveSyncQueue.MAX_STATE_BYTES + IV_BYTES + TAG_BYTES;
    private final AtomicFile file;

    DriveSyncQueueStore(Context context) {
        file = new AtomicFile(new File(context.getNoBackupFilesDir(), "drive-sync-state-v1"));
    }

    @Override public synchronized byte[] read() throws IOException {
        File base = file.getBaseFile();
        if (!base.exists() && !new File(base.getPath() + ".bak").exists()) {
            if (new File(base.getPath() + ".new").exists())
                throw new IOException("Interrupted Drive queue initialization");
            try {
                KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
                keys.load(null);
                if (keys.containsAlias(KEY)) throw new IOException("Established Drive queue state unavailable; recovery required");
                return null;
            } catch (GeneralSecurityException failure) {
                throw new IOException("Drive queue initialization cannot be verified", failure);
            }
        }
        try {
            if (base.length() > MAX_ENVELOPE || new File(base.getPath() + ".bak").length() > MAX_ENVELOPE)
                throw new IOException("Invalid encrypted Drive queue size");
            byte[] bytes = file.readFully();
            if (bytes.length <= IV_BYTES + TAG_BYTES || bytes.length > MAX_ENVELOPE)
                throw new IOException("Invalid encrypted Drive queue size");
            ByteBuffer data = ByteBuffer.wrap(bytes);
            byte[] iv = new byte[IV_BYTES];
            data.get(iv);
            byte[] ciphertext = new byte[data.remaining()];
            data.get(ciphertext);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, iv));
            cipher.updateAAD(BINDING);
            return cipher.doFinal(ciphertext);
        } catch (GeneralSecurityException | IllegalArgumentException failure) {
            throw new IOException("Drive queue cannot be read safely");
        }
    }

    @Override public synchronized void write(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length < 1 || bytes.length > DriveSyncQueue.MAX_STATE_BYTES)
            throw new IOException("Invalid Drive queue size");
        FileOutputStream output = null;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(true));
            cipher.updateAAD(BINDING);
            byte[] iv = cipher.getIV();
            if (iv.length != IV_BYTES) throw new IOException("Unexpected Drive queue IV");
            byte[] encrypted = cipher.doFinal(bytes);
            if (encrypted.length + iv.length > MAX_ENVELOPE) throw new IOException("Drive queue too large");
            output = file.startWrite();
            output.write(iv);
            output.write(encrypted);
            output.getFD().sync();
            file.finishWrite(output);
            output = null;
        } catch (GeneralSecurityException failure) {
            throw new IOException("Drive queue cannot be saved safely");
        } finally {
            if (output != null) file.failWrite(output);
        }
    }

    private static synchronized SecretKey key(boolean create) throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        java.security.Key existing = store.getKey(KEY, null);
        if (existing instanceof SecretKey secret) return secret;
        if (!create || existing != null) throw new GeneralSecurityException("Drive queue key unavailable");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        return generator.generateKey();
    }
}
