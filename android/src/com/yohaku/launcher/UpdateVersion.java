package com.yohaku.launcher;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 纯 Java 版本号工具：给 GitHub Release 更新提示用，不依赖 Android。 */
final class UpdateVersion {
    private static final Pattern CORE = Pattern.compile("\\d+(?:\\.\\d+)*");

    private UpdateVersion() {
    }

    /** 从 tag_name / versionName 里抽出版本主体；v0.3.221、0.3.221-beta 都取 0.3.221。 */
    static String normalize(String raw) {
        if (raw == null) return "";
        Matcher m = CORE.matcher(raw.trim());
        return m.find() ? m.group() : "";
    }

    /** 比较版本主体；a>b 返回正数，相等返回 0，a<b 返回负数。 */
    static int compare(String a, String b) {
        String[] pa = normalize(a).split("\\.");
        String[] pb = normalize(b).split("\\.");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            long va = part(pa, i);
            long vb = part(pb, i);
            if (va != vb) return va > vb ? 1 : -1;
        }
        return 0;
    }

    private static long part(String[] parts, int i) {
        if (i >= parts.length || parts[i] == null || parts[i].isEmpty()) return 0;
        try {
            return Long.parseLong(parts[i]);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
