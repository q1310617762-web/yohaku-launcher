package com.yohaku.launcher;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.URL;
import java.security.KeyPair;
import java.security.cert.X509Certificate;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSession;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLSocket;

/**
 * 纯 JDK 逻辑测试：LocalSend 自签证书 DER 生成、指纹计算、TLS 服务端/客户端握手与指纹校验。
 * 不依赖 Android 框架，build.sh 里与 EndpointPolicyTest / HttpRangeTest 一起跑。
 */
public final class LocalSendCryptoTest {
    private static int pass = 0;

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
        pass++;
    }

    public static void main(String[] args) throws Exception {
        KeyPair kp = LocalSendCrypto.generateRsaKeyPair();
        byte[] der = LocalSendCrypto.buildSelfSignedCert(kp, "Yohaku LocalSend Test");
        X509Certificate cert = LocalSendCrypto.parseCert(der);
        cert.checkValidity();
        cert.verify(kp.getPublic());
        check(cert.getSubjectX500Principal().getName().contains("CN=Yohaku LocalSend Test"), "CN");
        String fp = LocalSendCrypto.sha256Hex(cert.getEncoded());
        check(fp.length() == 64 && LocalSendCrypto.isSha256Fingerprint(fp), "fingerprint format");
        check(LocalSendCrypto.normalizeFingerprint(fp.toUpperCase() + ":" + fp.substring(0, 8)).startsWith(fp), "fingerprint normalize");
        check(LocalSendCrypto.parsePrivateKey(kp.getPrivate().getEncoded()) != null, "private key roundtrip");

        final SSLContext serverCtx = LocalSendCrypto.serverContext(kp.getPrivate(), cert);
        final SSLServerSocket ss = (SSLServerSocket) serverCtx.getServerSocketFactory().createServerSocket(0);
        final int port = ss.getLocalPort();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    SSLSocket s = (SSLSocket) ss.accept();
                    BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"));
                    String line;
                    while ((line = br.readLine()) != null && !line.isEmpty()) { /* consume headers */ }
                    OutputStream out = s.getOutputStream();
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 11\r\nConnection: close\r\n\r\n{\"ok\":true}".getBytes("UTF-8"));
                    out.flush();
                    s.close();
                } catch (Throwable e) {
                    System.out.println("server thread fail: " + e);
                }
            }
        }, "ls-test-server");
        t.setDaemon(true);
        t.start();

        HttpsURLConnection conn = (HttpsURLConnection) new URL("https://127.0.0.1:" + port + "/api/localsend/v2/info").openConnection();
        conn.setSSLSocketFactory(LocalSendCrypto.trustAllContext().getSocketFactory());
        conn.setHostnameVerifier(new HostnameVerifier() {
            @Override public boolean verify(String hostname, SSLSession session) { return true; }
        });
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(5000);
        conn.connect();
        java.security.cert.Certificate[] certs = conn.getServerCertificates();
        check(certs != null && certs.length > 0, "server cert");
        String gotFp = LocalSendCrypto.sha256Hex(certs[0].getEncoded());
        check(gotFp.equals(fp), "TLS server certificate fingerprint matches");
        int code = conn.getResponseCode();
        check(code == 200, "https status");
        conn.disconnect();
        ss.close();
        System.out.println("LocalSendCryptoTest: " + pass + "/" + pass + " passed");
    }
}
