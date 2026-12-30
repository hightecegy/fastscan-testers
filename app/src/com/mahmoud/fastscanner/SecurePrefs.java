package com.mahmoud.fastscanner;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** تخزين بيانات دخول الموقع مشفّرة بمفتاح في Android Keystore (مش نص صريح في الإعدادات). */
final class SecurePrefs {

    private static final String STORE = "scanak_secure";
    private static final String KEY = "scanak_login_key";

    private SecurePrefs() {}

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(STORE, Context.MODE_PRIVATE);
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY)) return (SecretKey) ks.getKey(KEY, null);
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(KEY,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return kg.generateKey();
    }

    static void put(Context c, String name, String value) {
        try {
            if (value == null || value.isEmpty()) { sp(c).edit().remove(name).apply(); return; }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = cipher.getIV();
            byte[] enc = cipher.doFinal(value.getBytes("UTF-8"));
            String packed = Base64.encodeToString(iv, Base64.NO_WRAP) + ":"
                    + Base64.encodeToString(enc, Base64.NO_WRAP);
            sp(c).edit().putString(name, packed).apply();
        } catch (Throwable t) {
            Diag.log("secure", "put fail " + t);
        }
    }

    static String get(Context c, String name) {
        try {
            String packed = sp(c).getString(name, null);
            if (packed == null) return "";
            int i = packed.indexOf(':');
            if (i <= 0) return "";
            byte[] iv = Base64.decode(packed.substring(0, i), Base64.NO_WRAP);
            byte[] enc = Base64.decode(packed.substring(i + 1), Base64.NO_WRAP);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(enc), "UTF-8");
        } catch (Throwable t) {
            Diag.log("secure", "get fail " + t);
            return "";
        }
    }

    static boolean has(Context c) {
        return !get(c, "smcUser").isEmpty() && !get(c, "smcPass").isEmpty();
    }
}
