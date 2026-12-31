package com.yohaku.launcher;

/** 纯 Java 单元测试：GitHub 更新提示的版本号提取与比较。 */
public final class UpdateVersionTest {
    private static int checks;

    private static void check(boolean cond, String label) {
        checks++;
        if (!cond) throw new AssertionError(label);
    }

    public static void main(String[] args) {
        check(UpdateVersion.normalize("v0.3.221").equals("0.3.221"), "normalize v prefix");
        check(UpdateVersion.normalize("0.3.221-beta").equals("0.3.221"), "normalize suffix");
        check(UpdateVersion.normalize("release-0.3.221").equals("0.3.221"), "normalize label");
        check(UpdateVersion.normalize(null).isEmpty(), "normalize null");
        check(UpdateVersion.compare("0.3.221", "0.3.218") > 0, "newer patch");
        check(UpdateVersion.compare("v0.3.221", "0.3.221") == 0, "v prefix ignored");
        check(UpdateVersion.compare("0.3.9", "0.3.10") < 0, "numeric segment order");
        check(UpdateVersion.compare("0.4", "0.3.221") > 0, "minor bump");
        check(UpdateVersion.compare("0.3.221", "0.3.221.0") == 0, "trailing zero");
        System.out.println("UpdateVersionTest OK (" + checks + " checks)");
    }
}
