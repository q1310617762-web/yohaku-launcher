package com.yohaku.launcher;

import java.net.URI;
import java.util.Locale;

/**
 * AI 接口地址安全策略：远程接口只允许 HTTPS；只有本机/内网地址才允许 HTTP。
 *
 * 单独成类是为了能在普通 JVM 上做单元测试（不依赖 Android 框架）。
 */
public final class EndpointPolicy {

    private EndpointPolicy() {
    }

    public static boolean isAllowedBase(String b) {
        if (b == null) return false;
        String s = b.trim();
        if (s.isEmpty()) return false;
        String low = s.toLowerCase(Locale.ROOT);
        if (low.startsWith("https://")) return true;
        if (!low.startsWith("http://")) return false;
        try {
            URI u = new URI(s);
            String host = u.getHost();
            if (host == null) return false;
            host = host.trim().toLowerCase(Locale.ROOT);
            if (host.startsWith("[") && host.endsWith("]")) {
                host = host.substring(1, host.length() - 1);
            }
            if (host.equals("localhost") || host.endsWith(".localhost")) return true;
            if (host.contains(":")) {
                return host.equals("::1") || host.equals("0:0:0:0:0:0:0:1")
                        || host.startsWith("fe80:") || host.startsWith("fc") || host.startsWith("fd");
            }
            String[] parts = host.split("\\.");
            if (parts.length != 4) return false;
            int[] ip = new int[4];
            for (int i = 0; i < 4; i++) {
                ip[i] = Integer.parseInt(parts[i]);
                if (ip[i] < 0 || ip[i] > 255) return false;
            }
            return ip[0] == 10 || ip[0] == 127
                    || (ip[0] == 172 && ip[1] >= 16 && ip[1] <= 31)
                    || (ip[0] == 192 && ip[1] == 168)
                    || (ip[0] == 169 && ip[1] == 254);
        } catch (Exception e) {
            return false;
        }
    }
}
