package com.yohaku.launcher;

/**
 * 小工具集合：跨文件反复出现的文本/颜色处理。
 *
 * 这里只放「纯函数」——不碰 Context、不读状态、不产生副作用，
 * 因此任何线程都能直接调用。
 */
final class TextUtil {

    private TextUtil() { }

    /**
     * 安全截断：绝不在 UTF-16 代理对中间切开。
     *
     * 直接用 substring(0, n) 切中文混 emoji 的串时，如果第 n 个位置正好落在
     * 一个 emoji（如 😀 占两个 char）的中间，会得到孤立的高位/低位代理字符。
     * 这种字符送去 TTS 会念成乱码，画到 Canvas 上会显示成方块。
     *
     * @param s   原串，null 返回 null
     * @param max 最大保留长度（按 char 计）
     */
    static String clamp(String s, int max) {
        if (s == null || max <= 0 || s.length() <= max) return s;
        int end = max;
        // 若末位是高代理，说明正好切在代理对中间，退一格
        if (end > 0 && Character.isHighSurrogate(s.charAt(end - 1))
                && end < s.length() && Character.isLowSurrogate(s.charAt(end))) {
            end--;
        }
        // 反过来：末位是低代理、前一位是高代理，同样要退（保证成对）
        if (end > 0 && Character.isLowSurrogate(s.charAt(end))) {
            if (Character.isHighSurrogate(s.charAt(end - 1))) end--;
        }
        return s.substring(0, end);
    }

    /**
     * 取首个「用户感知字符」——即完整的码点（emoji 不会被切成半个）。
     * 用于联系人头像首字这类场景。
     */
    static String firstGlyph(String s) {
        if (s == null || s.isEmpty()) return "";
        int cp = s.codePointAt(0);
        return s.substring(0, Character.charCount(cp));
    }

    /**
     * 相对亮度（0~1），sRGB 加权。全项目多处需要判断「底色是深还是浅」，
     * 统一到这里，避免各文件各写一套 0.299/0.587/0.114 且系数不一致。
     */
    static float luminance(int color) {
        int r = (color >> 16) & 0xFF;
        int g = (color >> 8) & 0xFF;
        int b = color & 0xFF;
        return (0.299f * r + 0.587f * g + 0.114f * b) / 255f;
    }
}