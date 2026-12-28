package com.yohaku.launcher;

/** HTTP 单段 Range 解析（纯 Java，便于单元测试）。 */
public final class HttpRange {

    public static final class Range {
        public final int start;
        public final int end;
        public final boolean partial;

        public Range(int start, int end, boolean partial) {
            this.start = start;
            this.end = end;
            this.partial = partial;
        }

        public int length() {
            return end - start + 1;
        }
    }

    private HttpRange() {
    }

    /**
     * 解析 bytes 范围；不合法或越界的范围退回完整 200（partial=false）。
     * 多段 Range 只取第一段，与 ZZZ 本地视频服务的既有行为保持一致。
     */
    public static Range parse(String range, int total) {
        if (total <= 0) return new Range(0, 0, false);
        int start = 0, end = total - 1;
        boolean partial = false;
        if (range != null && range.startsWith("bytes=")) {
            String spec = range.substring(6);
            int comma = spec.indexOf(',');
            if (comma >= 0) spec = spec.substring(0, comma);
            spec = spec.trim();
            int dash = spec.indexOf('-');
            if (dash >= 0) {
                String a = spec.substring(0, dash).trim();
                String b = spec.substring(dash + 1).trim();
                if (a.isEmpty() && b.isEmpty()) {
                    return new Range(0, total - 1, false);   // "bytes=-" 非法，按完整 200 处理
                }
                try {
                    if (!a.isEmpty()) {
                        start = Integer.parseInt(a);
                        if (!b.isEmpty()) end = Integer.parseInt(b);
                    } else {
                        start = Math.max(0, total - Integer.parseInt(b));
                    }
                    if (end >= total) end = total - 1;
                    if (start < 0) start = 0;
                    if (start <= end) partial = true;
                    else { start = 0; end = total - 1; partial = false; }
                } catch (NumberFormatException e) {
                    start = 0; end = total - 1; partial = false;
                }
            }
        }
        return new Range(start, end, partial);
    }
}
