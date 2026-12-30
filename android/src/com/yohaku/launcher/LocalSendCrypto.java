package com.yohaku.launcher;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.Charset;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * LocalSend 需要一张自签 HTTPS 证书：协议规定 HTTPS 模式下设备指纹 = 证书 DER 的 SHA-256。
 *
 * Android 标准库不带 BouncyCastle，这里用一小段手写 DER 编出 X.509 v3 证书，
 * 再由 CertificateFactory 解析回 X509Certificate 交给 SSLContext 使用。
 * 全部是标准 JDK API，桌面 JVM 也能直接跑单元测试。
 */
public final class LocalSendCrypto {
    private LocalSendCrypto() { }

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final String CERT_ALG = "SHA256withRSA";

    public static KeyPair generateRsaKeyPair() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048, new SecureRandom());
        return g.generateKeyPair();
    }

    /** 生成自签证书的 DER 字节，CN = commonName。 */
    public static byte[] buildSelfSignedCert(KeyPair kp, String commonName) throws Exception {
        if (kp == null) throw new IllegalArgumentException("keypair null");
        String cn = commonName == null || commonName.trim().isEmpty() ? "Yohaku LocalSend" : commonName.trim();

        // AlgorithmIdentifier: sha256WithRSAEncryption + NULL
        byte[] alg = seq(oid(new int[]{1, 2, 840, 113549, 1, 1, 11}), nul());
        byte[] name = seq(set(seq(oid(new int[]{2, 5, 4, 3}), utf8(cn))));
        byte[] validity = seq(utcTime("200101000000Z"), utcTime("491231235959Z"));
        byte[] version = explicit(0, integer(BigInteger.valueOf(2)));
        byte[] serialBytes = new byte[16];
        new SecureRandom().nextBytes(serialBytes);
        serialBytes[0] &= 0x7F;
        if (serialBytes[0] == 0) serialBytes[0] = 1;
        byte[] serial = integer(new BigInteger(1, serialBytes).add(BigInteger.ONE));

        byte[] tbs = seq(version, serial, alg, name, validity, name, kp.getPublic().getEncoded());

        Signature signer = Signature.getInstance(CERT_ALG);
        signer.initSign(kp.getPrivate());
        signer.update(tbs);
        byte[] sig = signer.sign();

        return seq(tbs, alg, bitString(sig));
    }

    public static X509Certificate parseCert(byte[] der) throws Exception {
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        return (X509Certificate) cf.generateCertificate(new ByteArrayInputStream(der));
    }

    public static PrivateKey parsePrivateKey(byte[] pkcs8) throws Exception {
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
    }

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return hex(md.digest(data));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String normalizeFingerprint(String fp) {
        if (fp == null) return "";
        StringBuilder sb = new StringBuilder();
        String s = fp.trim().toLowerCase(java.util.Locale.US);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')) sb.append(c);
        }
        return sb.toString();
    }

    public static boolean isSha256Fingerprint(String fp) {
        return normalizeFingerprint(fp).length() == 64;
    }

    public static SSLContext serverContext(PrivateKey key, X509Certificate cert) throws Exception {
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(null, null);
        char[] pass = "yohaku-ls".toCharArray();
        ks.setKeyEntry("yohaku", key, pass, new Certificate[]{cert});
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, pass);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, new SecureRandom());
        return ctx;
    }

    /** LocalSend 设备都是自签证书，用证书指纹校验代替 CA 链；这里只负责握手信任。 */
    public static SSLContext trustAllContext() throws Exception {
        TrustManager[] tm = new TrustManager[]{new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String authType) { }
            @Override public void checkServerTrusted(X509Certificate[] chain, String authType) { }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }};
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, tm, new SecureRandom());
        return ctx;
    }

    // ------------------------------------------------------------------ 极简 DER 编码

    private static String hex(byte[] b) {
        char[] hex = "0123456789abcdef".toCharArray();
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) {
            int v = x & 0xFF;
            sb.append(hex[v >>> 4]).append(hex[v & 0x0F]);
        }
        return sb.toString();
    }

    private static byte[] concat(byte[]... arrs) {
        int n = 0;
        for (byte[] a : arrs) n += a.length;
        byte[] out = new byte[n];
        int off = 0;
        for (byte[] a : arrs) {
            System.arraycopy(a, 0, out, off, a.length);
            off += a.length;
        }
        return out;
    }

    private static byte[] len(int n) {
        if (n < 0x80) return new byte[]{(byte) n};
        if (n <= 0xFF) return new byte[]{(byte) 0x81, (byte) n};
        if (n <= 0xFFFF) return new byte[]{(byte) 0x82, (byte) (n >>> 8), (byte) n};
        return new byte[]{(byte) 0x83, (byte) (n >>> 16), (byte) (n >>> 8), (byte) n};
    }

    private static byte[] tlv(int tag, byte[] content) {
        return concat(new byte[]{(byte) tag}, len(content.length), content);
    }

    private static byte[] seq(byte[]... parts) { return tlv(0x30, concat(parts)); }
    private static byte[] set(byte[]... parts) { return tlv(0x31, concat(parts)); }
    private static byte[] nul() { return new byte[]{0x05, 0x00}; }
    private static byte[] seqInt(int v) { return seq(integer(BigInteger.valueOf(v))); }
    private static byte[] explicit(int tagNo, byte[] content) { return tlv(0xA0 | tagNo, content); }

    private static byte[] integer(BigInteger v) {
        byte[] mag = v.toByteArray();
        return tlv(0x02, mag);
    }

    private static byte[] oid(int[] ids) {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        bo.write(ids[0] * 40 + ids[1]);
        for (int i = 2; i < ids.length; i++) {
            int v = ids[i];
            if (v < 128) {
                bo.write(v);
            } else {
                byte[] tmp = new byte[5];
                int p = 5;
                tmp[--p] = (byte) (v & 0x7F);
                v >>>= 7;
                while (v > 0) {
                    tmp[--p] = (byte) ((v & 0x7F) | 0x80);
                    v >>>= 7;
                }
                bo.write(tmp, p, 5 - p);
            }
        }
        return tlv(0x06, bo.toByteArray());
    }

    private static byte[] utf8(String s) { return tlv(0x0C, s.getBytes(UTF8)); }
    private static byte[] utcTime(String s) { return tlv(0x17, s.getBytes(UTF8)); }
    private static byte[] bitString(byte[] data) { return tlv(0x03, concat(new byte[]{0x00}, data)); }
}
