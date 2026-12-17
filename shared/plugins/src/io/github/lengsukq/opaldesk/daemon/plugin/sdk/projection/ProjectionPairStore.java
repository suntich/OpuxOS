package io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Helper-private opaque credentials. Bind each record to the protocol and selected device. */
public final class ProjectionPairStore {
    private final SharedPreferences records;
    private final String alias;

    public ProjectionPairStore(Context context, String protocol) {
        if (!protocol.matches("[a-z0-9]{1,32}")) throw new IllegalArgumentException();
        alias = "opaldesk.pair." + protocol;
        records = context.getSharedPreferences(alias, Context.MODE_PRIVATE);
    }

    private SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(alias)) return (SecretKey)store.getKey(alias, null);
        KeyGenerator keys = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        keys.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return keys.generateKey();
    }

    public boolean has(String peer) { return records.contains(peer); }
    public void forget(String peer) { records.edit().remove(peer).apply(); }

    public synchronized byte[] read(String peer) throws Exception {
        String value = records.getString(peer, null);
        if (value == null) return null;
        byte[] sealed = Base64.getDecoder().decode(value);
        if (sealed.length < 28 || sealed.length > 8220) throw new IllegalArgumentException();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, sealed, 0, 12));
        cipher.updateAAD(peer.getBytes(StandardCharsets.UTF_8));
        return cipher.doFinal(sealed, 12, sealed.length - 12);
    }

    public synchronized void save(String peer, byte[] value) throws Exception {
        if (value.length > 8192) throw new IllegalArgumentException();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        cipher.updateAAD(peer.getBytes(StandardCharsets.UTF_8));
        byte[] data = cipher.doFinal(value);
        byte[] iv = cipher.getIV();
        if (iv.length != 12) throw new IllegalStateException();
        byte[] sealed = Arrays.copyOf(iv, iv.length + data.length);
        System.arraycopy(data, 0, sealed, iv.length, data.length);
        if (!records.edit().putString(peer, Base64.getEncoder().encodeToString(sealed)).commit())
            throw new java.io.IOException("Credential storage unavailable");
    }
}
