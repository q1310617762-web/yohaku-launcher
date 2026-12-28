package com.yohaku.launcher;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.security.KeyStore;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * 本机密钥保护：用 Android Keystore 里的 AES-GCM 密钥加解密短字符串（如 API Key）。
 * 密钥不可导出；卸载/清除数据后旧密文无法解开，属于预期行为。
 *
 * v1 的 KeyGenParameterSpec 没关 randomizedEncryptionRequired，Android 16 会拒绝
 * 调用方自带 IV（CALLER_NONCE_PROHIBITED），导致 encrypt() 一直返回 null、Key 实际
 * 没有落盘。v2 改用独立 alias 并显式关闭该限制；decrypt 仍兼容 v1 旧密文。
 */
public final class SecretBox {

    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String ALIAS_V2 = "yohaku_secret_v2";
    private static final String ALIAS_V1 = "yohaku_secret_v1";
    private static final int GCM_TAG_BITS = 128;
    private static final int IV_BYTES = 12;

    private SecretBox() {
    }

    private static SecretKey existingKey(String alias) throws Exception {
        KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
        ks.load(null);
        KeyStore.Entry entry = ks.getEntry(alias, null);
        if (entry instanceof KeyStore.SecretKeyEntry) {
            return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
        }
        return null;
    }

    private static SecretKey key() throws Exception {
        SecretKey existing = existingKey(ALIAS_V2);
        if (existing != null) return existing;

        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
        kg.init(new KeyGenParameterSpec.Builder(ALIAS_V2,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                // Android 16 默认要求随机 IV；这里由 SecretBox 自己生成 12 字节 IV，
                // 不关这一项会抛 CALLER_NONCE_PROHIBITED，Key 会静默保存失败。
                .setRandomizedEncryptionRequired(false)
                .build());
        return kg.generateKey();
    }

    /** 加密；失败返回 null（调用方必须提示失败，不能假装已保存）。 */
    public static String encrypt(String plain) {
        if (plain == null || plain.isEmpty()) return "";
        try {
            byte[] iv = new byte[IV_BYTES];
            new SecureRandom().nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] body = c.doFinal(plain.getBytes("UTF-8"));
            byte[] out = new byte[iv.length + body.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(body, 0, out, iv.length, body.length);
            return Base64.encodeToString(out, Base64.NO_WRAP);
        } catch (Throwable t) {
            android.util.Log.e("YohakuSecret", "encrypt failed", t);
            return null;
        }
    }

    private static String decryptWith(String encoded, String alias) {
        try {
            SecretKey k = existingKey(alias);
            if (k == null) return null;
            byte[] all = Base64.decode(encoded, Base64.NO_WRAP);
            if (all.length <= IV_BYTES) return null;
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(GCM_TAG_BITS, all, 0, IV_BYTES));
            return new String(c.doFinal(all, IV_BYTES, all.length - IV_BYTES), "UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    /** 解密；优先 v2，再回退 v1 旧密文。密文损坏或密钥丢失时返回 null。 */
    public static String decrypt(String encoded) {
        if (encoded == null || encoded.isEmpty()) return "";
        String plain = decryptWith(encoded, ALIAS_V2);
        if (plain != null) return plain;
        return decryptWith(encoded, ALIAS_V1);
    }
}
