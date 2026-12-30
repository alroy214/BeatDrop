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
import java.security.MessageDigest;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONException;
import org.json.JSONObject;

/** One encrypted no-backup recovery record per selected video URI. No OAuth tokens. */
final class DriveUploadJournal {
    private static final String KEY = "beatdrop.drive.upload-journal.v1";
    private static final int MAX_BYTES = 16384;
    private final AtomicFile file;
    private final byte[] binding;

    record Entry(String owner, String digest, long size, String mime, String id,
                 String session, boolean complete, String permission) {
        Entry(String owner, String digest, long size, String mime, String id, String session, boolean complete) {
            this(owner, digest, size, mime, id, session, complete, "NONE");
        }
        Entry {
            if (owner == null) throw invalidRecord();
            if (!owner.matches("[0-9a-f]{64}")) throw invalidRecord();
            if (digest == null) throw invalidRecord();
            if (!digest.matches("[0-9a-f]{64}")) throw invalidRecord();
            if (size < 1) throw invalidRecord();
            if (mime == null) throw invalidRecord();
            if (!mime.matches("video/[A-Za-z0-9.+-]{1,64}")) throw invalidRecord();
            if (id == null) throw invalidRecord();
            if (!id.matches("[A-Za-z0-9_-]{1,200}")) throw invalidRecord();
            if (session != null) {
                if (session.length() > 4096) throw invalidRecord();
                if (complete) throw invalidRecord();
            }
            if (permission == null) throw invalidRecord();
            switch (permission) {
                case "NONE", "INTENT", "CONFIRMED" -> { }
                default -> throw invalidRecord();
            }
            if (!complete) {
                if (!"NONE".equals(permission)) throw invalidRecord();
            }
        }
        private static IllegalArgumentException invalidRecord() {
            return new IllegalArgumentException("Invalid Drive recovery record");
        }
        void verify(String selectedOwner, String selectedDigest, long selectedSize, String selectedMime)
                throws IOException {
            if (!owner.equals(selectedOwner) || !digest.equals(selectedDigest)
                    || size != selectedSize || !mime.equals(selectedMime))
                throw new IOException("Drive recovery belongs to a different account or video");
        }
        Entry withSession(String url) { return new Entry(owner, digest, size, mime, id, url, false); }
        Entry completed() { return new Entry(owner, digest, size, mime, id, null, true, permission); }
        Entry withPermission(String phase) { return new Entry(owner, digest, size, mime, id, null, true, phase); }
        @Override public String toString() { return "Drive upload recovery record"; }
    }

    DriveUploadJournal(Context context, String video) throws IOException {
        binding = hash(video).getBytes(StandardCharsets.US_ASCII);
        file = new AtomicFile(new File(context.getNoBackupFilesDir(), "drive-upload-" +
                new String(binding, StandardCharsets.US_ASCII)));
    }

    synchronized Entry read() throws IOException {
        if (!file.getBaseFile().exists() && !new File(file.getBaseFile().getPath() + ".bak").exists()) return null;
        try {
            byte[] bytes = file.readFully();
            if (bytes.length < 29 || bytes.length > MAX_BYTES) throw new IOException("Invalid Drive recovery size");
            ByteBuffer input = ByteBuffer.wrap(bytes);
            byte[] iv = new byte[12];
            input.get(iv);
            byte[] encrypted = new byte[input.remaining()];
            input.get(encrypted);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, iv));
            cipher.updateAAD(binding);
            JSONObject data = new JSONObject(new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8));
            if (data.getInt("version") != 1) throw new IOException("Unsupported Drive recovery version");
            return new Entry(data.getString("owner"), data.getString("digest"), data.getLong("size"),
                    data.getString("mime"), data.getString("id"), data.isNull("session") ? null : data.getString("session"),
                    data.getBoolean("complete"), data.optString("permission", "NONE"));
        } catch (GeneralSecurityException | JSONException | IllegalArgumentException fail) {
            throw new IOException("Drive recovery cannot be read safely");
        }
    }

    synchronized void save(Entry entry) throws IOException {
        FileOutputStream output = null;
        try {
            JSONObject data = new JSONObject().put("version", 1).put("owner", entry.owner())
                    .put("digest", entry.digest()).put("size", entry.size()).put("mime", entry.mime())
                    .put("id", entry.id()).put("session", entry.session() == null ? JSONObject.NULL : entry.session())
                    .put("complete", entry.complete()).put("permission", entry.permission());
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(true));
            cipher.updateAAD(binding);
            byte[] iv = cipher.getIV();
            if (iv.length != 12) throw new IOException("Unexpected Drive recovery IV");
            byte[] encrypted = cipher.doFinal(data.toString().getBytes(StandardCharsets.UTF_8));
            if (encrypted.length + iv.length > MAX_BYTES) throw new IOException("Drive recovery too large");
            output = file.startWrite();
            output.write(iv);
            output.write(encrypted);
            output.getFD().sync();
            file.finishWrite(output);
            output = null;
        } catch (GeneralSecurityException | JSONException fail) {
            throw new IOException("Drive recovery cannot be saved safely");
        } finally {
            if (output != null) file.failWrite(output);
        }
    }

    private static synchronized SecretKey key(boolean create) throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        java.security.Key existing = store.getKey(KEY, null);
        if (existing instanceof SecretKey secret) return secret;
        if (!create || existing != null) throw new GeneralSecurityException("Unavailable recovery key");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        return generator.generateKey();
    }

    static String hash(String text) throws IOException {
        try { return hex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch (GeneralSecurityException e) { throw new IOException("Missing source fingerprint support"); }
    }

    static String hex(byte[] data) {
        StringBuilder result = new StringBuilder(data.length * 2);
        for (byte b : data) result.append(Character.forDigit((b & 255) >>> 4, 16))
                .append(Character.forDigit(b & 15, 16));
        return result.toString();
    }
}
