package com.yohaku.launcher;

import java.util.ArrayList;

/** 一块磁贴：id（包名 / clock/battery/more / pic_xxx）+ 尺寸 + 显式格坐标 */
public class TileSpec {
    /** VPN 快捷磁贴：id = vpn:<客户端包名>，属于「小组件」入口，只做快捷启动与状态提示 */
    public static final String VPN_PREFIX = "vpn:";
    /** AI 桌面小组件：2×4，透明 Live2D + 对话 */
    public static final String AI_ID = "ai:dafeiyu";

    public String id;
    public int span;
    public int rowSpan;
    public int row;
    public int col;
    public boolean locked;
    /** 图片磁贴：图片文件的绝对路径列表（>=1 张） */
    public ArrayList<String> pics = new ArrayList<>();
    /** 磁贴背景色（0=用默认强调色）；系统磁贴时钟/电量可自定义 */
    public int bgColor = 0;
    /** 第三方 AppWidget：host 分配的 id 与 provider（用于重启后重建） */
    public int widgetId = -1;
    public String widgetProvider = "";
    /** 应用磁贴背面挂载的 AppWidget（如原神/星铁/绝区零游戏磁贴背面的米游社战绩） */
    public int backWidgetId = -1;
    public String backWidgetProvider = "";

    public TileSpec(String id, int span, int rowSpan, int row, int col) {
        this.id = id;
        this.span = span;
        this.rowSpan = rowSpan;
        this.row = row;
        this.col = col;
    }

    public TileSpec copy() {
        TileSpec t = new TileSpec(id, span, rowSpan, row, col);
        t.locked = locked;
        t.pics.addAll(pics);
        t.bgColor = bgColor;
        t.widgetId = widgetId;
        t.widgetProvider = widgetProvider;
        t.backWidgetId = backWidgetId;
        t.backWidgetProvider = backWidgetProvider;
        return t;
    }

    public boolean isSystem() {
        return "clock".equals(id) || "battery".equals(id) || "more".equals(id);
    }

    /** 独立的第三方 AppWidget 磁贴；应用磁贴背面的组件用 hasBackWidget() */
    public boolean isWidget() {
        return widgetId >= 0;
    }

    /** 应用磁贴背面是否挂了 AppWidget（不占用独立桌面格） */
    public boolean hasBackWidget() {
        return backWidgetId >= 0;
    }

    /** 图片磁贴：id 以 pic_ 开头 */
    public boolean isPicture() {
        return id != null && id.startsWith("pic_");
    }

    /** VPN 快捷磁贴：不要翻面，不走应用磁贴的背面逻辑 */
    public boolean isVpn() {
        return id != null && id.startsWith(VPN_PREFIX);
    }

    public boolean isAi() {
        return AI_ID.equals(id);
    }

    public int sizeClass() {
        if (span >= 3) return TileView.SZ_WIDE;
        if (span == 2) return TileView.SZ_MEDIUM;
        return TileView.SZ_SMALL;
    }

    public boolean overlaps(TileSpec o) {
        return col < o.col + o.span && o.col < col + span
                && row < o.row + o.rowSpan && o.row < row + rowSpan;
    }
}
