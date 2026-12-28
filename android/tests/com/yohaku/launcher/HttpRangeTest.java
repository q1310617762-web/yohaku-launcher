package com.yohaku.launcher;

/** 纯 Java 单元测试：ZZZ 本地视频服务的 Range 解析。 */
public final class HttpRangeTest {

    private static int checks;

    private static void check(String range, int total, int start, int end, boolean partial) {
        checks++;
        HttpRange.Range r = HttpRange.parse(range, total);
        if (r.start != start || r.end != end || r.partial != partial || r.length() != end - start + 1) {
            throw new AssertionError("Range(" + range + ", " + total + ") = {"
                    + r.start + "," + r.end + "," + r.partial + "}, expected {"
                    + start + "," + end + "," + partial + "}");
        }
    }

    public static void main(String[] args) {
        check(null, 100, 0, 99, false);
        check("bytes=0-", 100, 0, 99, true);
        check("bytes=10-20", 100, 10, 20, true);
        check("bytes=90-", 100, 90, 99, true);
        check("bytes=-10", 100, 90, 99, true);
        check("bytes=0-999", 100, 0, 99, true);
        check("bytes=20-0", 100, 0, 99, false);
        check("bytes=200-300", 100, 0, 99, false);
        check("bytes=abc-def", 100, 0, 99, false);
        check("bytes=-", 100, 0, 99, false);
        check("bytes=0-9,20-29", 100, 0, 9, true);
        check("bytes=50-999", 100, 50, 99, true);
        check("items=0-9", 100, 0, 99, false);
        check("bytes=-0", 100, 0, 99, false);
        check(null, 0, 0, 0, false);
        check("bytes=0-", 0, 0, 0, false);

        System.out.println("HttpRangeTest OK (" + checks + " checks)");
    }
}
