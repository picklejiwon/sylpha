package com.jeongwon.sylpha;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * 비밀값(비밀번호·Bearer 토큰) 전용 저장소.
 * 일반 설정 파일(sylpha_prefs)과 분리된 앱 전용 SharedPreferences 파일에
 * Android Keystore(AES-256-GCM)로 암호화해 저장한다.
 * 설정 JSON 내보내기(SettingsJson)에는 구조적으로 포함되지 않으며, 값은 절대 로그로 남기지 않는다.
 */
public final class SecretStore {

    private static final String PREFS = "sylpha_secrets";
    private static final String KEY_ALIAS = "sylpha_secret_key_v1";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String PREFIX_ENC = "enc1:";
    private static final String PREFIX_RAW = "raw1:";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    public static final String WEBDAV_PASSWORD = "backup_webdav_password";
    public static final String HTTP_TOKEN = "backup_http_token";
    public static final String UPDATE_TOKEN = "update_token";

    private SecretStore() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean has(Context c, String name) {
        return !get(c, name).isEmpty();
    }

    public static String get(Context c, String name) {
        String stored = sp(c).getString(name, "");
        if (stored == null || stored.isEmpty()) return "";
        try {
            if (stored.startsWith(PREFIX_ENC)) {
                byte[] all = Base64.decode(stored.substring(PREFIX_ENC.length()), Base64.NO_WRAP);
                if (all.length <= IV_BYTES) return "";
                byte[] iv = new byte[IV_BYTES];
                System.arraycopy(all, 0, iv, 0, IV_BYTES);
                Cipher cipher = Cipher.getInstance(TRANSFORMATION);
                cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), new GCMParameterSpec(TAG_BITS, iv));
                byte[] plain = cipher.doFinal(all, IV_BYTES, all.length - IV_BYTES);
                return new String(plain, StandardCharsets.UTF_8);
            }
            if (stored.startsWith(PREFIX_RAW)) {
                return new String(Base64.decode(stored.substring(PREFIX_RAW.length()), Base64.NO_WRAP), StandardCharsets.UTF_8);
            }
            return "";
        } catch (Exception e) {
            return "";
        }
    }

    public static void put(Context c, String name, String value) {
        if (value == null || value.isEmpty()) {
            remove(c, name);
            return;
        }
        String stored;
        try {
            byte[] plain = value.getBytes(StandardCharsets.UTF_8);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
            byte[] iv = cipher.getIV();
            byte[] enc = cipher.doFinal(plain);
            byte[] all = new byte[iv.length + enc.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(enc, 0, all, iv.length, enc.length);
            stored = PREFIX_ENC + Base64.encodeToString(all, Base64.NO_WRAP);
        } catch (Exception e) {
            // Keystore를 쓸 수 없는 기기: 앱 전용 저장소에만 보관(다른 앱·시스템 백업에서 접근 불가)
            stored = PREFIX_RAW + Base64.encodeToString(value.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        }
        sp(c).edit().putString(name, stored).apply();
    }

    public static void remove(Context c, String name) {
        sp(c).edit().remove(name).apply();
    }

    private static SecretKey getOrCreateKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) {
            return (SecretKey) ks.getKey(KEY_ALIAS, null);
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return kg.generateKey();
    }
}
