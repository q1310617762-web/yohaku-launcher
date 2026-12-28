package com.yohaku.launcher;

/** 纯 Java 单元测试：AI 接口地址安全策略。 */
public final class EndpointPolicyTest {

    private static int checks;

    private static void check(String url, boolean expected) {
        checks++;
        boolean actual = EndpointPolicy.isAllowedBase(url);
        if (actual != expected) {
            throw new AssertionError("isAllowedBase(" + url + ") = " + actual + ", expected " + expected);
        }
    }

    public static void main(String[] args) {
        check("https://api.deepseek.com/v1", true);
        check("HTTPS://EXAMPLE.COM/v1", true);
        check("https://192.168.1.2:11434/v1", true);
        check("http://localhost:11434/v1", true);
        check("http://host.localhost:11434/v1", true);
        check("http://127.0.0.1:8080", true);
        check("http://10.0.0.5:1234", true);
        check("http://172.16.0.1", true);
        check("http://172.31.255.255", true);
        check("http://192.168.1.10", true);
        check("http://169.254.1.1", true);
        check("http://[::1]:11434", true);
        check("http://[fd00::1]:11434", true);
        check("http://[fe80::1]:11434", true);

        check("http://example.com", false);
        check("http://8.8.8.8", false);
        check("http://172.15.0.1", false);
        check("http://172.32.0.1", false);
        check("http://192.169.1.1", false);
        check("http://127.0.0.1.evil.com", false);
        check("http://localhost.evil.com", false);
        check("http://[2001:db8::1]", false);
        check("ftp://example.com", false);
        check("example.com", false);
        check("http://", false);
        check(null, false);
        check("", false);
        check("   ", false);

        System.out.println("EndpointPolicyTest OK (" + checks + " checks)");
    }
}
