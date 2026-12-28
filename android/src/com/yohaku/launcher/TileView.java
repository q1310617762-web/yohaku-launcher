package com.yohaku.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.LinearGradient;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Animatable2;
import android.appwidget.AppWidgetHostView;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.view.TextureView;
import android.widget.FrameLayout;

import java.io.InputStream;

/**
 * 一个磁贴。自绘，不依赖子 View —— 27 个磁贴要跑满 165Hz。
 * 唯一例外：图片磁贴放视频时，内部挂一个 TextureView 走 MediaPlayer 真播放。
 */
public class TileView extends FrameLayout {

    public static final int KIND_APP = 0;
    public static final int KIND_CLOCK = 1;
    public static final int KIND_BATTERY = 2;
    public static final int KIND_MORE = 3;
    public static final int KIND_PIC = 4;   // 图片磁贴：自定义图片轮播
    public static final int KIND_WIDGET = 5; // 第三方 AppWidget（米游社战绩等）
    public static final int KIND_VPN = 6;    // 余白内置 VPN：一键启停，不翻面
    public static final int KIND_AI = 7;     // AI 小组件：透明 Live2D + 对话

    public static final int SZ_SMALL = 1;   // 1x1
    public static final int SZ_MEDIUM = 2;  // 2x2
    public static final int SZ_WIDE = 3;    // 4x2

    // 图标适配分类（设计方案 §12.1）
    public static final int ICON_FILL = 0;     // 立绘型：整块铺满，焦点偏上
    public static final int ICON_CONTAIN = 1;  // 符号型：居中 contain，保留底色，不硬裁
    public static final int ICON_LETTER = 2;   // 带字型：裁源图下缘 14% 去水印后满铺
    public static final int ICON_HOLO = 3;     // 彩虹全息：1×1 / 2×2 卡面 + 虹彩箔 + 银边

    // 13 磁贴差异化设计（原生整合 HTML demo 的三尺寸 UI + 动效）
    public static final int DESIGN_NONE = 0;
    public static final int DESIGN_CLOCK = 1, DESIGN_SETTINGS = 2, DESIGN_CALC = 3;
    public static final int DESIGN_SMS = 4, DESIGN_WEATHER = 5, DESIGN_GALLERY = 6;
    public static final int DESIGN_CAMERA = 7, DESIGN_MORE = 8, DESIGN_NOTES = 9;
    public static final int DESIGN_FILES = 10, DESIGN_CONTACTS = 11, DESIGN_RECORDER = 12, DESIGN_CALENDAR = 13;

    private int kind = KIND_APP;
    private int sz = SZ_MEDIUM;
    private int iconStyle = ICON_FILL;
    /** 虹彩卡面下缘裁切比例：米哈游三款图标底部带 miHoYo 条，全画幅会露出深色底角 */
    private float holoBottomCrop = 0f;
    /** 是否为 assets 里的定制整块素材（1x1/2x2/4x2 精确适配）：是则任何尺寸都满铺，不走模糊底+居中 */
    private boolean customArt = false;
    private String label = "";
    private String big = "";
    private String small = "";
    private String backBig = "";
    private String backSmall = "";
    private boolean showBack = false;
    private boolean fullBleed = false;
    private final RectF dstRect = new RectF();
    private final RectF srcRectF = new RectF();
    private final Rect srcRect = new Rect();
    private Rect iconBounds;
    private Bitmap blurBmp;
    private final Paint veilPaint = new Paint();
    private AppWidgetHostView widgetView;   // KIND_WIDGET 的唯一子 View，或应用背面组件
    /** true = 组件挂在应用磁贴背面；false = 独立组件磁贴 */
    private boolean widgetOnBack = false;
    /** 背面组件边缘底色：填平 RemoteViews 自带的透明边距，避免露出磁贴黑底 */
    private int backWidgetBg = 0;
    private boolean editingMode;
    /** 系统省电模式：停掉持续重绘与解码，保留静态首帧 */
    private boolean powerSaveMode = false;
    /** 应用级暂停（onPause/onDestroy）：停掉所有无限动画，避免后台空转 */
    private boolean paused = false;
    /** 进入暂停前用户是否在播放视频，恢复时按此还原播放意图 */
    private boolean videoWantedBeforePause = false;
    private boolean locked;
    private final Paint lockBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lockFg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF lockBtn = new RectF();
    private final Paint scrimPaint = new Paint();
    private int badge = 0;
    private Bitmap icon;
    /** 4×2 定制动画（animated WebP）。自绘 Drawable，不引入子 View */
    private Drawable animDrawable;
    private boolean animRunning = false;
    private final android.graphics.Rect animRect = new android.graphics.Rect();
    /** 背面信息面板：纯色底上展示应用名 + 副信息（替代原来的占位假消息） */
    private String backTitle = "";
    private String backSub = "";
    /** 购物磁贴专用物流背面：状态 + 承运商/运单 + 更新时间 */
    private boolean backShipping = false;
    private String shipApp = "";
    private String shipStatus = "";
    private String shipDetail = "";
    private long shipTime = 0L;
    private final TextPaint backTitlePaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final TextPaint backSubPaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final Paint backLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 媒体模式：正在播放时背面展示封面 + 曲目/视频标题 + 艺术家 */
    private boolean backMedia = false;
    private boolean backPlaying = false;
    private Bitmap backArt;
    private final RectF backArtRect = new RectF();
    private final Rect backArtSrc = new Rect();
    private final android.graphics.Path backArtClip = new android.graphics.Path();
    private final Paint backArtPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    /** 背面素材压暗层：定制素材当背面时先铺素材再压一层深色，保证文字可读又不脱离品牌视觉 */
    private final Paint backVeilPaint = new Paint();
    /** 未读消息背面：微信等通信类磁贴的专用消息面 */
    private boolean backUnread = false;
    private int unreadCount = 0;
    private String unreadSender = "";
    private String unreadText = "";
    private final Paint unreadBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unreadAccentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unreadLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint unreadCountPaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final TextPaint unreadLabelPaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final TextPaint unreadSenderPaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final TextPaint unreadMsgPaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    /** 正面「正在播放」信息条：播放器播放时常驻，不用翻页 */
    private boolean nowPlaying = false;
    private String npTitle = "";
    private String npArtist = "";
    private Bitmap npArt;
    private boolean npPlaying = false;
    private final RectF npArtRect = new RectF();
    private final Rect npArtSrc = new Rect();
    private final android.graphics.Path npArtClip = new android.graphics.Path();
    private final Paint npScrimPaint = new Paint();
    private final Paint npBarPaint = new Paint();
    private final TextPaint npTitlePaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final TextPaint npSubPaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final Paint npArtPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    /** repairTextPaints() 用的画笔引用表，懒建一次后复用，避免 onDraw 每帧分配。 */
    private TextPaint[] textPaintRefs;
    /** 计算器键位：内容恒定，放静态常量，别在 onDraw 里反复 new String[]。 */
    private static final String[] CALC_KEYS_WIDE = {
            "C", "(", ")", "÷", "7", "8", "9", "×", "4", "5", "6", "−", "1", "2", "3", "+"};
    private static final String[] CALC_KEYS_TALL = {
            "7", "8", "9", "÷", "4", "5", "6", "×", "1", "2", "3", "−"};
    private final Paint npBgPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint npVeilPaint = new Paint();
    private final Paint npProgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint npPlayBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint npPlayCirclePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint npGlyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 无封面时的兜底方块底色 + 居中应用图标 */
    private final Paint npCoverFallbackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint npCoverIconPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private static final int ACCENT_PLAYER = 0xFFFF3D78;   // 播放进度色（品红系）

    // 电量磁贴：环形电量表
    private final Paint battBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint battTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint battArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint battPctPaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final TextPaint battSmallPaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final Paint battBoltPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Path battBoltPath = new android.graphics.Path();

    // VPN 快捷磁贴：环形电源键 + 客户端名 + 当前 VPN 连接状态
    private String vpnPkg = "";
    private String vpnLabel = "";
    private String vpnNode = "";
    private boolean vpnConnected = false;
    private final Paint vpnBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint vpnRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint vpnGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint vpnKeyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint vpnLabelPaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final TextPaint vpnStatusPaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final TextPaint vpnCapPaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);

    private int accent = 0xFFD80073;
    private boolean lightSkin;
    /** 像素星球皮肤：深底 #0B0B16 / 表面 #151528 / 品红+青 / 2dp 圆角 */
    private boolean pixelSkin;
    /** 糖果皮肤：奶油底 / 果冻色卡 / 30dp 圆角 / 糖霜高光 */
    private boolean candySkin;
    /** 死之执政 · RONOVA：深赤面板 / 1px 红边 / 4dp 圆角 / 金强调 */
    private boolean ronovaSkin;
    /** 空月之歌 · MOON：深靛夜空 / 冰蓝满月 / 银白星轨 */
    private boolean moonSkin;
    /** RONOVA v8 黄金法阵：应用所属七元素（0风 1水 2岩 3火 4雷 5冰 6草，-1=默认） */
    private int ronovaElem = -1;
    // RONOVA v8 专用画笔/路径：独立实例，避免污染其它皮肤的共享画笔状态
    private final TextPaint rnText = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rnPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rnStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path rnPath = new Path();
    private final Path rnPath2 = new Path();
    private final RectF rnRect = new RectF();
    /** RONOVA 磁贴底板 shader 缓存：按 (W,H,尺寸档) 复用，避免每帧新建渐变 */
    private float rnGlassW = -1f, rnGlassH = -1f;
    private int rnGlassSz = -1;
    private Shader rnGlassBg, rnGlassGlow, rnGlassHl;
    /** RONOVA 时钟文本缓存：分钟/日期变化才重算，绘制热路径不再 String.format/拼数组 */
    private static final String[] RN_WEEK_CN = {"日", "一", "二", "三", "四", "五", "六"};
    private int rnClockMinuteKey = Integer.MIN_VALUE;
    private int rnClockYmdKey = Integer.MIN_VALUE;
    private String rnClockTime = "", rnClockMonthDay = "", rnClockWeek = "", rnClockDateWeek = "";
    private static final int RN_PEARL = 0xFFFFF1C4;
    private static final int RN_DIM = 0xFFD9B27A;
    private static final int RN_DIM2 = 0xFFB99763;
    private static final int RN_LABEL = 0xFFE2BD82;
    private static final int RN_LABEL_EN = 0xFF9E7A49;
    private static final int RN_ROSE = 0xFFE4525C;
    private static final int RN_GOLD = 0xFFD9A441;
    private static final int RN_GOLD_HI = 0xFFFFF1C4;
    private static final int RN_GOLD_LO = 0xFFC78A33;
    private static final int RN_CRIMSON = 0xFFC4182A;
    private static final int RN_CRIMSON_LO = 0xFF5C0A12;
    private static final float[] RN_EQ_PATTERN = {0.30f, 0.62f, 0.44f, 0.84f, 0.52f, 0.96f,
            0.38f, 0.70f, 0.48f, 0.88f, 0.58f, 0.34f};
    private final Paint candyEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint candyBodyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint candyGlossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint candyShadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint candyDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ronovaPanelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ronovaEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ronovaGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 毛玻璃采样用：磁贴自身的绘制矩形（复用已有的 srcRect） */
    private final android.graphics.RectF tileRect = new android.graphics.RectF();
    private int candyTop = 0xFFFFFFFF;
    private int candyBottom = 0xFFFFFFFF;
    private int candyInk = 0xFF0F172A;
    private int candySub = 0xFF55657D;
    private int candyAccent = 0xFF2457F5;
    private float candyRadius;
    private boolean candyShellDrawn;
    private final Path candyClipPath = new Path();
    /** 当前这帧是否画在白底上（决定 sk() 是否把白字变深字） */
    private boolean whiteBase;
    private boolean lastWhiteBase;
    /** 信息层文字色：底色亮用深字，底色暗用白字（浅色皮肤尤其重要） */
    private int infoInk = 0xFFFFFFFF;
    private int tileColor = 0;
    private boolean dimmed = false;
    private boolean selected = false;
    private float dens = 1f;
    private final Paint dimPaint = new Paint();
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Paint bgPaint = new Paint();
    private final Paint pressPaint = new Paint();
    private final Paint iconPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    // 彩虹全息 overlay：全进程只解码一次，所有磁贴共用同一对 Bitmap
    private static Bitmap sHoloFoil;
    private static boolean sHoloTried;
    private final Paint holoFoilPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Path holoClip = new Path();
    private final RectF holoCard = new RectF();
    private static final float HOLO_RADIUS_RATIO = 0.16f;
    private final TextPaint namePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint bigPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint smallPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint badgePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    private final Rect iconRect = new Rect();
    private final RectF tmpRect = new RectF();

    private float padL, padT, padB;
    private float nameBaseline;
    private String drawnName = "";

    // ==== 13 磁贴差异化设计 ====
    private int design = DESIGN_NONE;
    private float designPhase = 0f;
    private android.animation.ValueAnimator designAnim;
    private String infoName = "", infoData = "";      // 名称 + 数据信息层
    private String smsFrom = "", smsText = "";        // 短信磁贴
    private String[] contactRows = new String[0];      // 通讯录磁贴：name|phone
    private boolean contactsGranted = false;           // 已授权但没联系人时，不误导用户去授权
    private String[] calendarEvents = new String[0];   // 日历磁贴：接下来 2 条日程
    private boolean calendarGranted = false;
    private String weatherTemp = "", weatherCond = "", weatherAir = "";
    private int weatherIcon = Weather.WX_SUN;
    private Bitmap[] galleryPics = null;              // 相册磁贴图片
    private final Paint designPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint infoPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint digitPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    // 日历磁贴：独立的字体样式，避免污染其它设计磁贴
    private final TextPaint calTitlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint calSmallPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint calNumPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    // ==== 时钟磁贴背面：日历 + 天气 ====
    private java.util.Calendar cbCal;
    private String cbTemp = "", cbCond = "", cbCity = "";
    private String cbHum = "", cbWind = "";
    private int cbIcon = 0;
    /** 天气磁贴背面：地点 + 今日/明日高低温 + 观测时间 */
    private String wbCity = "", wbHigh = "", wbLow = "", wbHigh2 = "", wbLow2 = "", wbUpdated = "";
    /** 背面入场进度：0 全无 → 1 完整出场；翻到背面时重新跑一遍，做日历逐行浮现 + 天气滑入 */
    private float cbProgress = 1f;
    private android.animation.ValueAnimator cbAnim;
    /** 背面常驻动效：图标呼吸 / 光芒旋转 / 像素扫描 / 糖纸扫光 */
    private float cbPhase = 0f;
    private android.animation.ValueAnimator cbIdleAnim;
    private final TextPaint cbBig = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final TextPaint cbSmall = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final Paint cbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 背面特效专用：极光带的高斯模糊，MaskFilter 只建一次 */
    private final Paint cbBlur = new Paint(Paint.ANTI_ALIAS_FLAG);

    public TileView(Context c) {
        super(c);
        setWillNotDraw(false);   // ViewGroup 默认跳过 onDraw，这里必须保持自绘
        float d = c.getResources().getDisplayMetrics().density;
        dens = d;
        candyRadius = 8f * d;
        cbBlur.setMaskFilter(new android.graphics.BlurMaskFilter(18f * d, android.graphics.BlurMaskFilter.Blur.NORMAL));
        dimPaint.setColor(sk(0x26000000));
        veilPaint.setColor(sk(0x4D000000));
        backVeilPaint.setColor(sk(0x99000000));
        unreadBgPaint.setColor(sk(0xFF0C1411));
        unreadAccentPaint.setColor(sk(0xFF2BD67B));
        unreadLinePaint.setColor(sk(0x33FFFFFF));
        unreadLinePaint.setStrokeWidth(1.2f * d);
        unreadCountPaint.setColor(sk(0xFFF4F7F5));
        unreadCountPaint.setTypeface(Typeface.DEFAULT);
        unreadLabelPaint.setColor(sk(0xB3FFFFFF));
        unreadLabelPaint.setTypeface(Typeface.DEFAULT);
        unreadSenderPaint.setColor(sk(0xF2FFFFFF));
        unreadSenderPaint.setTypeface(Typeface.DEFAULT);
        unreadMsgPaint.setColor(sk(0xB3FFFFFF));
        unreadMsgPaint.setTypeface(Typeface.DEFAULT);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(2f * d);
        borderPaint.setColor(sk(0xFFFFFFFF));
        padL = 11 * d;
        padT = 10 * d;
        padB = 10 * d;

        bgPaint.setStyle(Paint.Style.FILL);

        holoFoilPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SCREEN));
        holoFoilPaint.setAlpha(148);
        ensureHoloAssets(c);

        pressPaint.setColor(sk(0x33000000));

        linePaint.setColor(sk(0xFFFFFFFF));
        linePaint.setStrokeWidth(2.2f * d);
        linePaint.setStyle(Paint.Style.FILL);

        namePaint.setColor(sk(0xFFFFFFFF));
        namePaint.setTextSize(13 * d);
        namePaint.setTypeface(Typeface.DEFAULT);
        namePaint.setShadowLayer(3.5f * d, 0, 1f * d, 0x99000000);

        bigPaint.setColor(sk(0xFFFFFFFF));
        bigPaint.setTextSize(33 * d);
        bigPaint.setTypeface(Typeface.DEFAULT);
        bigPaint.setLetterSpacing(-0.03f);

        smallPaint.setColor(sk(0xE6FFFFFF));
        smallPaint.setTextSize(10 * d);
        smallPaint.setTypeface(Typeface.DEFAULT);

        battTrackPaint.setStyle(Paint.Style.STROKE);
        battTrackPaint.setColor(sk(0xFF2C3340));
        battArcPaint.setStyle(Paint.Style.STROKE);
        battPctPaint.setColor(sk(0xFFFFFFFF));
        battPctPaint.setTypeface(Typeface.DEFAULT);
        battSmallPaint.setColor(sk(0xFF9AA6B8));
        battSmallPaint.setTypeface(Typeface.DEFAULT);
        battBoltPaint.setColor(sk(0xFF7BE495));

        badgePaint.setColor(sk(0xFFFFFFFF));
        badgePaint.setTextSize(15 * d);
        badgePaint.setTypeface(Typeface.DEFAULT);

        infoPaint.setColor(sk(0xFFFFFFFF));
        infoPaint.setTextSize(11 * d);
        infoPaint.setTypeface(Typeface.DEFAULT);
        infoPaint.setShadowLayer(3f * d, 0, 1f * d, 0x99000000);
        digitPaint.setColor(sk(0xFFFFFFFF));
        digitPaint.setTypeface(Typeface.DEFAULT);
        digitPaint.setTextSize(28 * d);

        calTitlePaint.setColor(sk(0xFFFFFFFF));
        calTitlePaint.setTypeface(Typeface.DEFAULT);
        calSmallPaint.setColor(sk(0xD9FFFFFF));
        calSmallPaint.setTypeface(Typeface.DEFAULT);
        calNumPaint.setColor(sk(0xFFFFFFFF));
        calNumPaint.setTypeface(Typeface.DEFAULT);
        calNumPaint.setTextAlign(Paint.Align.CENTER);

        npTitlePaint.setColor(sk(0xFFFFFFFF));
        npTitlePaint.setTypeface(Typeface.DEFAULT);
        npSubPaint.setColor(sk(0xD9FFFFFF));
        npSubPaint.setTypeface(Typeface.DEFAULT);
        npVeilPaint.setColor(sk(0xA0000000));                 // 封面底压暗 62%
        npProgPaint.setColor((lightSkin || candySkin) ? 0xFF2457F5 : (pixelSkin ? 0xFF22E1FF : ACCENT_PLAYER));
        npPlayCirclePaint.setColor(sk(0x33000000));          // 播放按钮底盘
        npGlyphPaint.setColor(sk(0xFFFFFFFF));

        setClickable(true);
        setCameraDistance(8000f * d);
    }

    /** 全进程解码一次彩虹全息 overlay；失败时静默回退普通铺满，不影响启动。 */
    private static void ensureHoloAssets(Context c) {
        if (sHoloTried) return;
        synchronized (TileView.class) {
            if (sHoloTried) return;
            sHoloTried = true;
            Context app = c.getApplicationContext();
            try (InputStream in = app.getAssets().open("holo/rainbow_foil_1024.png")) {
                sHoloFoil = BitmapFactory.decodeStream(in);
            } catch (Exception ignored) { Logs.once("TileView.java:435", ignored); }
        }
    }

    public void setKind(int k) { kind = k; }

    /** AI 小组件：整个磁贴只放透明 WebView，不画底/边框 */
    public void setAiView(AiLive2DView v) {
        if (aiView != null) removeView(aiView);
        aiView = v;
        if (v != null) {
            v.setBackgroundColor(0x00000000);
            addView(v, new FrameLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }
    }

    public AiLive2DView getAiView() { return aiView; }
    public int getKind() { return kind; }
    public boolean isBackShown() { return showBack; }

    /** 挂第三方 AppWidget 的 HostView；磁贴本身只负责尺寸、选中态和编辑态。 */
    public void setWidgetView(AppWidgetHostView v) {
        widgetOnBack = false;
        backWidgetBg = 0;
        installWidgetView(v);
    }

    /** 应用磁贴背面挂组件：正面完全不显示，翻到背面才显示并接管触摸。 */
    public void setBackWidgetView(AppWidgetHostView v) {
        widgetOnBack = true;
        installWidgetView(v);
    }

    /** 设置背面组件的补边底色（需在 setBackWidgetView 之后调用）。 */
    public void setBackWidgetBackground(int color) {
        backWidgetBg = color;
        if (widgetView != null && widgetOnBack) widgetView.setBackgroundColor(color);
        invalidate();
    }

    private void installWidgetView(AppWidgetHostView v) {
        if (widgetView != null) removeView(widgetView);
        widgetView = v;
        if (v != null) {
            v.setPadding(0, 0, 0, 0);
            if (widgetOnBack && backWidgetBg != 0) v.setBackgroundColor(backWidgetBg);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT);
            if (widgetOnBack) {
                // 再向外扩 3dp，把 RemoteViews 外侧约 10px 的透明/描边压到磁贴边界外
                int bleed = (int) (3 * getResources().getDisplayMetrics().density);
                lp.setMargins(-bleed, -bleed, -bleed, -bleed);
            }
            addView(v, lp);
            // 背面组件先保持不可见但参与布局：RemoteViews 可以在翻面之前就把数据/尺寸准备好
            updateWidgetState();
        } else {
            invalidate();
        }
    }

    public AppWidgetHostView getWidgetView() { return widgetView; }
    public boolean hasBackWidgetView() { return widgetOnBack && widgetView != null; }

    /** 根据当前正/背面与编辑态，决定组件是否显示、是否吃触摸。 */
    private void updateWidgetState() {
        if (widgetView == null) return;
        boolean visible = !widgetOnBack || showBack;
        widgetView.setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
        setWidgetInteractive(widgetView, visible && !editingMode);
    }

    /** 编辑态彻底让小组件不接管触摸，桌面才能拖动/选中；退出编辑再恢复。 */
    private void setWidgetInteractive(View v, boolean enabled) {
        if (v == null) return;
        v.setEnabled(enabled);
        v.setClickable(enabled);
        v.setLongClickable(enabled);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                setWidgetInteractive(g.getChildAt(i), enabled);
            }
        }
    }

    // ==== 设计磁贴接口 ====
    public void setDesign(int d) { design = d; updateDesignAnim(); invalidate(); }
    public int getDesign() { return design; }
    public void setDesignInfo(String name, String data) {
        infoName = name == null ? "" : name;
        infoData = data == null ? "" : data;
        invalidate();
    }
    public void setSmsData(String from, String text) {
        smsFrom = from == null ? "" : from; smsText = text == null ? "" : text; invalidate();
    }
    public void setWeatherData(String temp, String cond, String air) {
        setWeatherData(temp, cond, air, weatherIcon);
    }
    public void setWeatherData(String temp, String cond, String air, int icon) {
        weatherTemp = temp == null ? "" : temp;
        weatherCond = cond == null ? "" : cond;
        weatherAir = air == null ? "" : air;
        weatherIcon = icon;
        invalidate();
    }

    /** 天气磁贴背面：城市、今日/明日高低温、观测时间（数据由 Weather 提供） */
    public void setWeatherForecast(String city, String high, String low, String high2, String low2, String updated) {
        wbCity = city == null ? "" : city;
        wbHigh = high == null ? "" : high;
        wbLow = low == null ? "" : low;
        wbHigh2 = high2 == null ? "" : high2;
        wbLow2 = low2 == null ? "" : low2;
        wbUpdated = updated == null ? "" : updated;
        if (showBack) invalidate();
    }
    public void setGalleryPics(Bitmap[] pics) { galleryPics = pics; invalidate(); }
    public void setContactsData(String[] rows) {
        contactRows = rows == null ? new String[0] : rows;
        invalidate();
    }
    public void setContactsGranted(boolean granted) {
        contactsGranted = granted;
        invalidate();
    }
    public void setCalendarEvents(String[] events) {
        calendarEvents = events == null ? new String[0] : events;
        invalidate();
    }
    public void setCalendarGranted(boolean granted) {
        calendarGranted = granted;
        invalidate();
    }

    /** 时钟磁贴背面数据：当月日历 + 当前天气 */
    public void setClockBack(java.util.Calendar cal, String temp, String cond, String city, int wx,
                             String hum, String wind) {
        cbCal = cal;
        cbTemp = temp == null ? "" : temp;
        cbCond = cond == null ? "" : cond;
        cbCity = city == null ? "" : city;
        cbIcon = wx;
        cbHum = hum == null ? "" : hum;
        cbWind = wind == null ? "" : wind;
        if (showBack) invalidate();
    }

    /** 翻到背面时重新播放一次背面的入场动效 */
    private void updateBackAnim() {
        if (cbAnim != null) { cbAnim.cancel(); cbAnim = null; }
        if (!showBack) { cbProgress = 1f; updateCbIdleAnim(); return; }
        if (paused) { cbProgress = 1f; updateCbIdleAnim(); return; }
        cbProgress = 0f;
        cbAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        cbAnim.setDuration(620);
        cbAnim.setStartDelay(90);           // 等卡片转过 90° 再开始，翻到背面时内容已经在长
        cbAnim.setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f));
        cbAnim.addUpdateListener(a -> { cbProgress = (float) a.getAnimatedValue(); invalidate(); });
        cbAnim.start();
        updateCbIdleAnim();
    }

    /** 翻到背面后保持低频图标动效；正面、编辑、省电、暂停时一律停掉。 */
    private void updateCbIdleAnim() {
        boolean need = showBack && !paused && !powerSaveMode && !editingMode;
        if (need && cbIdleAnim == null) {
            cbPhase = 0f;
            cbIdleAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
            cbIdleAnim.setDuration(5200);
            cbIdleAnim.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            cbIdleAnim.setInterpolator(new android.view.animation.LinearInterpolator());
            cbIdleAnim.addUpdateListener(a -> { cbPhase = (float) a.getAnimatedValue(); invalidate(); });
            cbIdleAnim.start();
        } else if (!need && cbIdleAnim != null) {
            cbIdleAnim.cancel();
            cbIdleAnim = null;
            cbPhase = 0f;
        }
    }

    private long designDuration() {
        switch (design) {
            case DESIGN_SETTINGS: return 8000;
            case DESIGN_NOTES: case DESIGN_FILES: case DESIGN_SMS: return 2000;
            case DESIGN_CAMERA: case DESIGN_RECORDER: return 3000;
            default: return 4000;
        }
    }
    private void updateDesignAnim() {
        boolean rnIdle = ronovaSkin && design == DESIGN_NONE
                && (kind == KIND_APP || kind == KIND_BATTERY);
        boolean mnIdle = moonSkin && design == DESIGN_NONE
                && (kind == KIND_APP || kind == KIND_BATTERY);
        boolean need = (design != DESIGN_NONE || rnIdle || mnIdle) && !editingMode && !showBack
                && !animRunning && !powerSaveMode && !paused;
        if (need && designAnim == null) {
            designAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
            designAnim.setDuration(designDuration());
            designAnim.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            designAnim.setInterpolator(new android.view.animation.LinearInterpolator());
            designAnim.addUpdateListener(a -> { designPhase = (float) a.getAnimatedValue(); invalidate(); });
            designAnim.start();
        } else if (!need && designAnim != null) {
            designAnim.cancel(); designAnim = null; designPhase = 0f;
        }
    }

    public int getSizeClass() { return sz; }

    /** 抓当前磁贴完整画面给闲置特效用（离屏重绘一次，不改自身状态） */
    public Bitmap snapshot() {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return null;
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        super.draw(c);
        return b;
    }

    public void setSizeClass(int s) {
        sz = s;
        applySize();
    }

    /** 用图标自己的主色当底，圆角接缝就看不出来了 */
    public void setTileColor(int c) {
        tileColor = c;
        invalidate();
    }

    /** 皮肤：light = 专业·冷灰蓝（8dp 圆角裁切）；ink = 经典·墨（直角）。 */

    /** 像素星球皮肤：2dp 圆角裁切 + 深色表面 */

    /** 钴蓝秩序（内部仍是 candy 键）：8dp 圆角裁切 + 中性无衬线字重，告别圆润糖果字。 */
    public void setCandySkin(boolean candy) {
        candySkin = candy;
        if (!candy) {
            namePaint.setTypeface(Typeface.DEFAULT);
            namePaint.setShadowLayer(3.5f * dens, 0, 1f * dens, 0x99000000);
            invalidate();
            return;
        }
        // 首次绘制时强制刷新一次默认字色，否则会保留构造期的白字
        lastWhiteBase = false;
        setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v, android.graphics.Outline o) {
                float r = Math.min(candyRadius, Math.min(v.getWidth(), v.getHeight()) * 0.30f);
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r);
            }
        });
        setClipToOutline(true);
        try {
            namePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        } catch (Throwable ignored) {
            namePaint.setTypeface(Typeface.DEFAULT);
        }
        // 白底深字：不加投影/光晕，保持钴蓝秩序的平面层级。
        namePaint.clearShadowLayer();
        invalidate();
    }

    /** 死之执政 · RONOVA：4dp 圆角裁切、白发字、深赤面板与 1px 红边。 */
    public void setRonovaElement(int e) { ronovaElem = e; invalidate(); }

    public void setRonovaSkin(boolean rn) {
        ronovaSkin = rn;
        if (!rn) {
            invalidate();
            return;
        }
        final float r = 4f * getResources().getDisplayMetrics().density;
        setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r);
            }
        });
        setClipToOutline(true);
        try {
            namePaint.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        } catch (Throwable ignored) {
            namePaint.setTypeface(Typeface.DEFAULT);
        }
        namePaint.setShadowLayer(5f * dens, 0, 1.2f * dens, 0xCC060407);
        lastWhiteBase = false;
        applySkinDefaults();
        invalidate();
    }

    /** 空月之歌 · MOON：14dp 圆角玻璃卡、冰白衬线字、深靛星夜面板与银蓝边。 */
    public void setMoonSkin(boolean mn) {
        moonSkin = mn;
        if (!mn) {
            invalidate();
            return;
        }
        final float r = 14f * getResources().getDisplayMetrics().density;
        setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v, android.graphics.Outline o) {
                float rr = Math.min(r, Math.min(v.getWidth(), v.getHeight()) * 0.18f);
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), rr);
            }
        });
        setClipToOutline(true);
        try {
            namePaint.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        } catch (Throwable ignored) {
            namePaint.setTypeface(Typeface.DEFAULT);
        }
        namePaint.setShadowLayer(5f * dens, 0, 1.2f * dens, 0xAA040A1C);
        lastWhiteBase = false;
        applySkinDefaults();
        invalidate();
    }

    /** 当前磁贴的钴蓝色板：所有磁贴统一白卡；仅保留蓝 / 青 / 石墨三个强调层级。 */
    private void updateCandyPalette() {
        candyTop = 0xFFFFFFFF;
        candyBottom = 0xFFFFFFFF;
        candyInk = 0xFF0F172A;
        candySub = 0xFF55657D;
        candyAccent = 0xFF2457F5;
        if (design == DESIGN_WEATHER || design == DESIGN_GALLERY || design == DESIGN_CALC
                || design == DESIGN_RECORDER || kind == KIND_BATTERY) {
            candyAccent = 0xFF0F8F8E;
            return;
        }
        if (design == DESIGN_NONE) {
            int flavor = Math.abs((label == null ? 0 : label.hashCode()) % 3);
            if (flavor == 1) candyAccent = 0xFF0F8F8E;
            else if (flavor == 2) candyAccent = 0xFF55657D;
        }
    }

    private static int candyAlpha(int color, int alpha) {
        return (alpha << 24) | (color & 0x00FFFFFF);
    }

    /** 钴蓝秩序卡片：白底、细线边、统一圆角；不再画糖霜、果冻渐变和糖粒。 */
    private void drawCandyShell(Canvas c, boolean colored) {
        int W = getWidth(), H = getHeight();
        if (W <= 0 || H <= 0) return;
        float r = Math.min(candyRadius, Math.min(W, H) * 0.30f);
        RectF body = new RectF(0, 0, W, H);

        candyBodyPaint.setShader(null);
        candyBodyPaint.setColor(candyTop);
        c.drawRoundRect(body, r, r, candyBodyPaint);

        // 1dp 细线边：在白底上负责分出卡片，而不是用粉色描边。
        float inset = Math.max(0.5f, 0.5f * dens);
        candyEdgePaint.setStyle(Paint.Style.STROKE);
        candyEdgePaint.setStrokeWidth(Math.max(1f, dens));
        candyEdgePaint.setColor(0xFFE2E8F0);
        c.drawRoundRect(new RectF(inset, inset, W - inset, H - inset),
                Math.max(0, r - inset), Math.max(0, r - inset), candyEdgePaint);
    }

    public void setPixelSkin(boolean p) {
        pixelSkin = p;
        if (!p) { invalidate(); return; }
        final float r = 2f * getResources().getDisplayMetrics().density;
        setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r);
            }
        });
        setClipToOutline(true);
        // HUD 层：数字统一等宽
        digitPaint.setTypeface(android.graphics.Typeface.MONOSPACE);
        bigPaint.setTypeface(android.graphics.Typeface.MONOSPACE);
        cbBig.setTypeface(android.graphics.Typeface.MONOSPACE);
        npTitlePaint.setTypeface(android.graphics.Typeface.MONOSPACE);
        invalidate();
    }

    public void setSkin(boolean light) {
        lightSkin = light;
        lastWhiteBase = !light;
        final float r = light ? 8f * getResources().getDisplayMetrics().density : 0f;
        if (r > 0f) {
            setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(android.view.View v, android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r);
                }
            });
            setClipToOutline(true);
        } else {
            setOutlineProvider(null);
            setClipToOutline(false);
        }
        invalidate();
    }

    /**
     * 皮肤调色：把原版「墨」配色映射成浅色皮肤（白底/深字/青强调）。
     * 只作用于写死的色值，动图/封面等位图不受影响。
     */

    /** 白底/彩底切换时重设默认文字色（各绘制方法里还会按需覆盖） */
    private void applySkinDefaults() {
        int fg = moonSkin ? 0xFFEAF3FF : (ronovaSkin ? 0xFFFFF1C4
                : (whiteBase
                ? (candySkin ? candyInk : 0xFF0F172A)
                : 0xFFFFFFFF));
        int dim = moonSkin ? 0xFF9FC3EE : (ronovaSkin ? 0xFFD9B27A
                : (whiteBase
                ? (candySkin ? candySub : 0xFF55657D)
                : 0xE6FFFFFF));
        namePaint.setColor(fg);
        bigPaint.setColor(fg);
        smallPaint.setColor(dim);
        infoPaint.setColor(moonSkin ? 0xFFBFE0FF : (ronovaSkin ? 0xFFE8B44A : fg));
        digitPaint.setColor(fg);
        battPctPaint.setColor(fg);
        battSmallPaint.setColor(dim);
        backTitlePaint.setColor(fg);
        backSubPaint.setColor(dim);
        calTitlePaint.setColor(fg);
        calSmallPaint.setColor(dim);
        calNumPaint.setColor(fg);
        cbBig.setColor(fg);
        cbSmall.setColor(dim);
        npTitlePaint.setColor(fg);
        npSubPaint.setColor(dim);
        unreadCountPaint.setColor(fg);
        unreadLabelPaint.setColor(dim);
        unreadSenderPaint.setColor(fg);
        unreadMsgPaint.setColor(dim);
    }

    private int sk(int c) {
        if (moonSkin) {
            int a = (c >>> 24) & 0xFF;
            if (a == 0) return c;
            float lum = TextUtil.luminance(c);
            if (lum > 0.88f) return (a << 24) | 0xEAF3FF;
            if (lum > 0.62f) return (a << 24) | 0x9FC3EE;
            if (lum > 0.36f) return (a << 24) | 0x5E80B2;
            return c;
        }
        if (ronovaSkin) {
            int a = (c >>> 24) & 0xFF;
            if (a == 0) return c;
            float lum = TextUtil.luminance(c);
            if (lum > 0.88f) return (a << 24) | 0xFFF7F2;
            if (lum > 0.62f) return (a << 24) | 0xD9BEC2;
            return c;
        }
        if (pixelSkin) {
            int a = (c >>> 24) & 0xFF;
            if (a == 0) return c;
            int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
            float lum = TextUtil.luminance(c);
            if (lum > 0.78f) {
                if (a > 0xE0) return 0xFFE9E6FF;
                return (a << 24) | 0xA09CC8;
            }
            return c;
        }
        if (candySkin && whiteBase) {
            int a = (c >>> 24) & 0xFF;
            if (a == 0) return c;
            int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
            float lum = TextUtil.luminance(c);
            if (lum < 0.26f) return a >= 0xF0 ? 0xFFFFFFFF : (((a / 2) << 24) | 0xFFF1F5F9);
            if (lum > 0.76f) {
                if (a > 0xE0) return candyInk;
                if (a > 0xA0) return candySub;
                return ((a * 3 / 4) << 24) | (candySub & 0x00FFFFFF);
            }
            if (r > 110 && b > 55 && g < 90) return candyAccent;
            return c;
        }
        if (!lightSkin || !whiteBase) return c;
        int a = (c >>> 24) & 0xFF;
        if (a == 0) return c;
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        float lum = TextUtil.luminance(c);
        // 深色面板底 → 浅色表面
        if (lum < 0.26f) {
            if (a >= 0xF0) return 0xFFFFFFFF;
            return ((a / 2) << 24) | 0xF1F5F9;
        }
        // 近白文字 → 深色文字
        if (lum > 0.76f) {
            if (a > 0xE0) return 0xFF0F172A;
            if (a > 0xA0) return 0xFF55657D;
            return ((a * 3 / 4) << 24) | 0x55657D;
        }
        // 品牌品红 → 青（浅色皮肤的大字/图形用色）
        if (r > 110 && b > 55 && g < 90) return 0xFF0B7A79;
        return c;
    }

    public void setAccent(int color) {
        accent = color;
        invalidate();
    }

    public void setLabel(String s) {
        label = s == null ? "" : s;
        drawnName = "";
        invalidate();
    }

    public void setIcon(Bitmap b) {
        icon = b;
        blurBmp = null;
        invalidate();
    }

    /**
     * 绝区零皮肤专用：原生磁贴板整屏 GONE 不可见，把本磁贴持有的位图引用放掉（不 recycle，共享位图可能还被缓存引用）。
     * 只在隐藏板上调用；切皮肤走 recreate() 整板重建，不会再用这些旧引用。
     */
    public void dropHiddenBitmaps() {
        icon = null;
        blurBmp = null;
        backArt = null;
        npArt = null;
        animDrawable = null;
        animRunning = false;
    }

    /** 缩到 24px 再放大当背景，等于一次廉价高斯模糊（不依赖 RenderEffect） */
    private Bitmap blurOf(Bitmap src) {
        if (blurBmp != null) return blurBmp;
        try {
            int w = 24;
            int h = Math.max(6, Math.round(24f * src.getHeight() / (float) src.getWidth()));
            blurBmp = Bitmap.createScaledBitmap(src, w, h, true);
        } catch (Exception e) {
            blurBmp = src;
        }
        return blurBmp;
    }

    /** 图标里真正有像素的范围（自适应图标自带一圈透明安全区，要裁掉才铺得满） */
    public void setIconBounds(Rect r) {
        iconBounds = r;
        invalidate();
    }

    public void setTexts(String bigText, String smallText) {
        big = bigText == null ? "" : bigText;
        small = smallText == null ? "" : smallText;
        invalidate();
    }

    /** 余白内置 VPN：节点名、当前是否已连接 */
    public void setVpn(String nodeLabel, boolean connected) {
        vpnNode = nodeLabel == null ? "" : nodeLabel.trim();
        vpnLabel = "余白 VPN";
        vpnConnected = connected;
        kind = KIND_VPN;
        showBack = false;
        invalidate();
    }

    /** 兼容旧调用：不再显示客户端图标 */
    public void setVpn(String pkg, String clientLabel, Bitmap clientIcon, boolean connected) {
        vpnPkg = pkg == null ? "" : pkg;
        setVpn(clientLabel, connected);
    }

    public void setVpnConnected(boolean connected) {
        if (vpnConnected == connected) return;
        vpnConnected = connected;
        invalidate();
    }

    public void setVpnNode(String node) {
        String n = node == null ? "" : node.trim();
        if (vpnNode.equals(n)) return;
        vpnNode = n;
        invalidate();
    }

    public boolean isVpn() {
        return kind == KIND_VPN;
    }

    public String getVpnPkg() {
        return vpnPkg;
    }

    public void setBackTexts(String bigText, String smallText) {
        backBig = bigText == null ? "" : bigText;
        backSmall = smallText == null ? "" : smallText;
    }

    /** 绕 X 轴翻到背面/正面；到 90° 时换内容并翻到 -180°，看起来就是一张卡片转了过去 */
    public void setFlipped(boolean toBack) {
        if (kind == KIND_VPN) return;   // VPN 快捷磁贴没有背面，也不参与随机翻面
        if (showBack == toBack && getRotationX() == 0f) return;
        if (getWidth() > 0) setCameraDistance(getWidth() * 8f);   // 大磁贴也别透视过头
        android.animation.ValueAnimator a =
                android.animation.ValueAnimator.ofFloat(0f, 1f).setDuration(600);
        a.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        a.addUpdateListener(an -> {
            float f = (float) an.getAnimatedValue();
            float angle = toBack ? f * 180f : (1f - f) * 180f;
            boolean wasBack = showBack;
            if (angle < 90f) {
                showBack = false;
                setRotationX(angle);
            } else {
                showBack = true;
                setRotationX(angle - 180f);
            }
            // 中段轻微收缩，翻面时是"卡片转过去"而不是纸片闪一下
            float s = 1f - 0.07f * (float) Math.sin(Math.PI * f);
            setScaleX(s);
            setScaleY(s);
            if (wasBack != showBack) { updateDesignAnim(); updateBackAnim(); updateWidgetState(); }
            invalidate();
        });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator an) {
                setScaleX(1f);
                setScaleY(1f);
                updateDesignAnim();
                updateWidgetState();
            }
        });
        a.start();
    }

    /**
     * 图片磁贴翻页：绕 Y 轴把当前面翻过去，中点换成新图再翻回来。
     * 到 90° 时换 bitmap（此时正面朝侧面，看不到换图瞬间）。
     */
    public void flipTo(Bitmap next) {
        if (next == null || isFlipping) return;
        isFlipping = true;
        android.animation.ValueAnimator a =
                android.animation.ValueAnimator.ofFloat(0f, 1f).setDuration(620);
        a.setInterpolator(new android.view.animation.DecelerateInterpolator(1.2f));
        a.addUpdateListener(an -> {
            float f = (float) an.getAnimatedValue();
            if (f < 0.5f) {
                setRotationY(-f * 180f);          // 0 -> -90（翻出去）
            } else {
                if (!swapped) { icon = next; blurBmp = null; swapped = true; invalidate(); }
                setRotationY((1f - f) * 180f);    // +90 -> 0（翻回来）
            }
        });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator an) {
                setRotationY(0f); isFlipping = false; swapped = false;
                icon = next; blurBmp = null; invalidate();
            }
        });
        a.start();
    }

    private boolean isFlipping = false;
    private boolean swapped = false;

    // ==== 图片磁贴切换过渡动效（5 种随机） ====
    public static final int TRANS_CROSSFADE = 0;  // 交叉溶解
    public static final int TRANS_SLIDE = 1;      // 推进滑入
    public static final int TRANS_KENBURNS = 2;   // 缩放淡入（Ken Burns）
    public static final int TRANS_CUBE = 3;       // 3D 立方翻转
    public static final int TRANS_BLINDS = 4;     // 百叶窗切片
    private boolean transitioning = false;
    private int transFx = TRANS_CROSSFADE;
    private float transProgress = 0f;
    private Bitmap transFrom, transTo;
    private android.animation.ValueAnimator transAnim;

    /** 图片磁贴过渡切换：随机传 TRANS_* 之一 */
    public void transitionTo(Bitmap next, int fx) {
        if (next == null || transitioning || isFlipping) return;
        transitioning = true;
        transFx = fx;
        transFrom = icon;
        transTo = next;
        transProgress = 0f;
        transAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        transAnim.setDuration(fx == TRANS_BLINDS ? 760 : 620);
        transAnim.setInterpolator(fx == TRANS_SLIDE
                ? new android.view.animation.DecelerateInterpolator(1.2f)
                : new android.view.animation.LinearInterpolator());
        transAnim.addUpdateListener(a -> { transProgress = (float) a.getAnimatedValue(); invalidate(); });
        transAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator an) { finishTransition(); }
            @Override public void onAnimationCancel(android.animation.Animator an) { finishTransition(); }
        });
        transAnim.start();
    }
    private void finishTransition() {
        icon = transTo; blurBmp = null;
        transitioning = false; transFrom = null; transTo = null; transProgress = 0f;
        transAnim = null;
        invalidate();
    }

    /** 在 onDraw 里绘制过渡态；返回 true 表示本次由过渡接管绘制 */
    private boolean drawTransition(Canvas c) {
        if (!transitioning || transFrom == null || transTo == null) return false;
        float t = transProgress;
        switch (transFx) {
            case TRANS_CROSSFADE: {
                drawCoverImg(c, transFrom, 1f - t);
                drawCoverImg(c, transTo, t);
                break;
            }
            case TRANS_SLIDE: {
                float w = getWidth();
                drawCoverImgOffset(c, transFrom, -w * t, 1f);
                drawCoverImgOffset(c, transTo, w * (1f - t), 1f);
                break;
            }
            case TRANS_KENBURNS: {
                drawZoomImg(c, transFrom, 1f + 0.12f * t, 1f - t);
                drawZoomImg(c, transTo, 0.88f + 0.12f * t, t);
                break;
            }
            case TRANS_CUBE: {
                // 用 scaleX 模拟立方翻转的透视收放，配合 alpha
                float mid = Math.abs(t - 0.5f) * 2f;   // 1→0→1
                if (t < 0.5f) drawScaledX(c, transFrom, mid);
                else drawScaledX(c, transTo, mid);
                break;
            }
            case TRANS_BLINDS: {
                int strips = 6;
                float sh = getHeight() / (float) strips;
                for (int i = 0; i < strips; i++) {
                    float delay = i * 0.06f;
                    float lt = Math.max(0f, Math.min(1f, (t - delay) / (1f - delay)));
                    float y = i * sh;
                    c.save();
                    c.clipRect(0, y, getWidth(), y + sh);
                    drawCoverImg(c, transFrom, 1f - lt);
                    drawCoverImg(c, transTo, lt);
                    c.restore();
                }
                break;
            }
        }
        return true;
    }
    private void drawCoverImg(Canvas c, Bitmap b, float alpha) {
        if (b == null || b.isRecycled() || alpha <= 0f) return;
        int old = iconPaint.getAlpha();
        iconPaint.setAlpha((int) (255 * Math.max(0f, Math.min(1f, alpha))));
        drawCoverBitmap(c, b);
        iconPaint.setAlpha(old);
    }
    private void drawCoverBitmap(Canvas c, Bitmap b) {
        float vw = getWidth(), vh = getHeight();
        float s = Math.max(vw / b.getWidth(), vh / b.getHeight()) * 1.02f;
        float w = b.getWidth() * s, h = b.getHeight() * s;
        float left = (vw - w) / 2f, top = (vh - h) / 2f;
        if (h > vh) top = -(h - vh) * 0.35f;
        dstRect.set(left, top, left + w, top + h);
        srcRect.set(0, 0, b.getWidth(), b.getHeight());
        c.drawBitmap(b, srcRect, dstRect, iconPaint);
    }
    private void drawCoverImgOffset(Canvas c, Bitmap b, float dx, float alpha) {
        if (b == null || b.isRecycled()) return;
        c.save(); c.translate(dx, 0); drawCoverImg(c, b, alpha); c.restore();
    }
    private void drawZoomImg(Canvas c, Bitmap b, float scale, float alpha) {
        if (b == null || b.isRecycled()) return;
        c.save(); c.translate(getWidth()/2f, getHeight()/2f); c.scale(scale, scale);
        c.translate(-getWidth()/2f, -getHeight()/2f);
        drawCoverImg(c, b, alpha); c.restore();
    }
    private void drawScaledX(Canvas c, Bitmap b, float sx) {
        if (b == null || b.isRecycled()) return;
        c.save(); c.translate(getWidth()/2f, 0); c.scale(Math.max(0.01f, sx), 1f);
        c.translate(-getWidth()/2f, 0); drawCoverImg(c, b, 1f); c.restore();
    }

    /** 直接换图（无动效，用于初始化/编辑态） */
    public void setPicture(Bitmap b) {
        if (transAnim != null) { transAnim.cancel(); transAnim = null; }
        transitioning = false; transFrom = null; transTo = null;
        icon = b; blurBmp = null; setRotationY(0f); invalidate();
    }

    /** 设置背面信息面板内容（应用名 + 副信息，如版本号）；非空即启用纯色背面 */
    public void setBackInfo(String title, String sub) {
        backMedia = false;
        backUnread = false;
        backShipping = false;
        unreadCount = 0;
        backArt = null;
        backTitle = title == null ? "" : title;
        backSub = sub == null ? "" : sub;
        invalidate();
    }

    /**
     * 设置背面为未读消息面。count<=0 时恢复普通背面内容。
     * 目前用于微信：有未读就翻到消息面，没有未读就正常显示磁贴。
     */
    public void setUnreadInfo(int count, String sender, String text) {
        if (count <= 0) {
            backUnread = false;
            backShipping = false;
            unreadCount = 0;
            unreadSender = "";
            unreadText = "";
            invalidate();
            return;
        }
        backMedia = false;
        backShipping = false;
        backArt = null;
        backUnread = true;
        unreadCount = count;
        unreadSender = sender == null ? "" : sender;
        unreadText = text == null ? "" : text;
        backTitle = "微信";
        backSub = "";
        invalidate();
    }

    /** 当前背面是否是未读消息面（MainActivity 用于判断读完后是否翻回正面） */
    public boolean isUnreadBackShown() { return backUnread; }

    /** 购物磁贴背面：显示最新一条物流状态。没有状态时不要调用。 */
    public void setShippingInfo(String appLabel, String status, String detail, long time) {
        backMedia = false;
        backUnread = false;
        backArt = null;
        unreadCount = 0;
        backShipping = true;
        shipApp = appLabel == null ? "" : appLabel;
        shipStatus = shortShipStatus(status == null || status.isEmpty() ? "物流更新" : status);
        shipDetail = detail == null ? "" : detail;
        shipTime = time;
        backTitle = shipStatus;      // 通用背面入口靠非空标题触发
        backSub = shipDetail;
        invalidate();
    }

    /** 1×1 背面很窄，长状态先压成短词；2×2 保留原状态 */
    private String shortShipStatus(String s) {
        if (sz != SZ_SMALL) return s;
        if (s.contains("今天送达")) return "今天送达";
        if (s.contains("明天送达")) return "明天送达";
        if (s.contains("派送") || s.contains("配送") || s.contains("派件")) return "派送中";
        if (s.contains("签收") || s.contains("代收") || s.contains("投递")) return "已签收";
        if (s.contains("到达") || s.contains("取件") || s.contains("驿站")) return "已到达";
        if (s.contains("运输") || s.contains("发货") || s.contains("揽收")) return "运输中";
        return s;
    }

    public boolean isShippingBackShown() { return backShipping; }

    /** 播放器按钮命中类型 */
    public static final int PLAYER_BTN_NONE = 0;
    public static final int PLAYER_BTN_PREV = 1;
    public static final int PLAYER_BTN_PLAY = 2;
    public static final int PLAYER_BTN_NEXT = 3;
    public static final int PLAYER_BTN_PROGRESS = 4;
    private final RectF btnPrev = new RectF();
    private final RectF btnPlay = new RectF();
    private final RectF btnNext = new RectF();
    private final RectF progressBar = new RectF();
    /** 播放进度 0~1，由外部同步 */
    private float npProgress = 0f;
    /** 呼吸/脉冲动效相位 0~1 */
    private float npPulse = 0f;
    private android.animation.ValueAnimator npAnim;
    /** 按钮点击回调：0=无 1=上一曲 2=播放/暂停 3=下一曲 4=进度(fraction 通过 tag 传) */
    private PlayerControlListener playerListener;
    public interface PlayerControlListener {
        void onControl(int button, float fraction);
    }
    public void setPlayerControlListener(PlayerControlListener l) { playerListener = l; }

    /** 由 MainActivity 在 onClick 里调用：把按钮事件转给监听者 */
    public void onPlayerControl(int button, float fraction) {
        if (playerListener != null) playerListener.onControl(button, fraction);
    }

    /** 是否处于播放界面（正面完整播放器） */
    public boolean isPlayerActive() { return nowPlaying && !editingMode; }

    /** 按钮命中判定（供 MainActivity 的 onClick 调用；坐标是磁贴内坐标） */
    public int playerButtonAt(float x, float y) {
        if (!nowPlaying) return PLAYER_BTN_NONE;
        if (btnPlay.contains(x, y)) return PLAYER_BTN_PLAY;
        if (btnPrev.contains(x, y)) return PLAYER_BTN_PREV;
        if (btnNext.contains(x, y)) return PLAYER_BTN_NEXT;
        if (progressBar.contains(x, y)) return PLAYER_BTN_PROGRESS;
        return PLAYER_BTN_NONE;
    }

    /** 进度条点击位置 → 0~1 比例 */
    public float progressFractionAt(float x) {
        if (progressBar.width() <= 0) return 0f;
        return Math.max(0f, Math.min(1f, (x - progressBar.left) / progressBar.width()));
    }

    /** 设置正面播放界面；仅 2×2 / 4×2 生效，title 为空则恢复常态图标 */
    public void setNowPlaying(String title, String artist, Bitmap art, boolean playing, float progress) {
        boolean eligible = (sz == SZ_MEDIUM || sz == SZ_WIDE);
        boolean on = eligible && title != null && !title.isEmpty();
        if (!on && !nowPlaying) return;
        nowPlaying = on;
        npTitle = on ? title : "";
        npArtist = artist == null ? "" : artist;
        npArt = art;
        npPlaying = playing;
        npProgress = Math.max(0f, Math.min(1f, progress));
        updatePlayerAnim();
        invalidate();
    }

    /** 播放/暂停时启停呼吸动效（只 invalidate，不碰布局） */
    private void updatePlayerAnim() {
        boolean want = nowPlaying && npPlaying && !editingMode && !powerSaveMode && !paused;
        if (want && npAnim == null) {
            npAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
            npAnim.setDuration(1800);
            npAnim.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            npAnim.setInterpolator(new android.view.animation.LinearInterpolator());
            npAnim.addUpdateListener(a -> { npPulse = (float) a.getAnimatedValue(); invalidate(); });
            npAnim.start();
        } else if (!want && npAnim != null) {
            npAnim.cancel();
            npAnim = null;
            npPulse = 0f;
        }
    }

    /** 设置背面为「正在播放」信息：封面 + 标题 + 艺术家/播放状态 */
    public void setBackMedia(String title, String artist, Bitmap art, boolean playing) {
        backMedia = true;
        backUnread = false;
        backShipping = false;
        unreadCount = 0;
        backArt = art;
        backPlaying = playing;
        backTitle = title == null ? "" : title;
        backSub = artist == null ? "" : artist;
        invalidate();
    }

    /** 按目标框比例在源图里中心裁切，避免封面被拉伸变形 */
    private void drawCenterCrop(Canvas c, Bitmap b, RectF dst, Rect src) {
        if (b == null || b.isRecycled() || dst.width() <= 0 || dst.height() <= 0) return;
        float bw = b.getWidth(), bh = b.getHeight();
        if (bw <= 0 || bh <= 0) return;
        float target = dst.width() / dst.height();
        float sw = bw, sh = bh;
        if (bw / bh > target) sw = bh * target;
        else sh = bw / target;
        float left = (bw - sw) / 2f, top = (bh - sh) / 2f;
        src.set((int) Math.floor(left), (int) Math.floor(top),
                (int) Math.ceil(left + sw), (int) Math.ceil(top + sh));
        c.drawBitmap(b, src, dst, backArtPaint);
    }

    /** 未读消息背面：微信绿点 + 大数字 + 最新联系人/内容，信息优先于装饰 */
    private void drawUnreadPanel(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0 || unreadCount <= 0) return;
        c.drawColor(sk(unreadBgPaint.getColor()));

        boolean wide = sz == SZ_WIDE;
        boolean small = sz == SZ_SMALL;
        float pad = Math.max(10 * dens, Math.min(w, h) * 0.072f);
        float dotR = Math.max(2.2f * dens, Math.min(w, h) * 0.009f);
        float topCy = pad + 7 * dens;
        unreadLabelPaint.setTextSize(9.4f * dens);
        unreadLabelPaint.setColor(sk(0xB8FFFFFF));
        unreadAccentPaint.setColor(sk(0xFF2BD67B));

        c.drawCircle(pad + dotR, topCy, dotR, unreadAccentPaint);
        c.drawText("微信", pad + dotR * 2 + 5 * dens,
                topCy + unreadLabelPaint.getTextSize() * 0.34f, unreadLabelPaint);
        if (!small) {
            String tag = "新消息";
            float tagW = unreadLabelPaint.measureText(tag);
            c.drawText(tag, w - pad - tagW,
                    topCy + unreadLabelPaint.getTextSize() * 0.34f, unreadLabelPaint);
        }

        String countStr = unreadCount > 99 ? "99+" : String.valueOf(unreadCount);
        unreadCountPaint.setTextSize(wide ? 42 * dens
                : (small ? 24 * dens : 38 * dens));
        unreadCountPaint.setColor(sk(0xFFF4F7F5));
        float countW = unreadCountPaint.measureText(countStr);
        float textX = small ? (w - countW) / 2f : pad;
        float countBase = wide ? h * 0.61f : (small ? h * 0.63f : h * 0.50f);
        c.drawText(countStr, textX, countBase, unreadCountPaint);

        if (!small) {
            unreadLabelPaint.setTextSize(9.5f * dens);
            float labelBase = countBase - unreadCountPaint.getTextSize() * 0.11f;
            c.drawText("条未读", textX + countW + 4 * dens, labelBase, unreadLabelPaint);
        } else {
            unreadLabelPaint.setTextSize(8.4f * dens);
            String unit = "条未读";
            float unitW = unreadLabelPaint.measureText(unit);
            c.drawText(unit, (w - unitW) / 2f, countBase + 16 * dens, unreadLabelPaint);
            return;
        }

        String sender = unreadSender == null ? "" : unreadSender.trim();
        String msg = unreadText == null ? "" : unreadText.trim();
        if (sender.isEmpty() || sender.equals("微信")) sender = "微信新消息";
        if (msg.isEmpty()) msg = "点按查看消息";

        unreadSenderPaint.setTextSize((wide ? 12.5f : 12f) * dens);
        unreadMsgPaint.setTextSize((wide ? 10.4f : 9.6f) * dens);
        unreadSenderPaint.setColor(sk(0xF2FFFFFF));
        unreadMsgPaint.setColor(sk(0xB8FFFFFF));

        if (wide) {
            float dividerX = w * 0.34f;
            unreadLinePaint.setColor(sk(0x26FFFFFF));
            c.drawLine(dividerX, h * 0.24f, dividerX, h - pad * 0.7f, unreadLinePaint);

            float textLeft = w * 0.39f;
            float textW = w - pad - textLeft;
            float senderBase = h * 0.31f;
            float msgBase = h * 0.47f;
            c.drawCircle(textLeft + 3 * dens, senderBase - unreadSenderPaint.getTextSize() * 0.24f,
                    2.2f * dens, unreadAccentPaint);
            String s = TextUtils.ellipsize(sender, unreadSenderPaint,
                    textW - 8 * dens, TextUtils.TruncateAt.END).toString();
            c.drawText(s, textLeft + 8 * dens, senderBase, unreadSenderPaint);

            String m = TextUtils.ellipsize(msg, unreadMsgPaint,
                    textW, TextUtils.TruncateAt.END).toString();
            c.drawText(m, textLeft, msgBase, unreadMsgPaint);
            unreadLabelPaint.setTextSize(8.6f * dens);
            unreadLabelPaint.setColor(sk(0x73FFFFFF));
            c.drawText("点按打开微信", textLeft, h * 0.64f, unreadLabelPaint);
        } else {
            unreadLinePaint.setColor(sk(0x2EFFFFFF));
            c.drawLine(pad, h * 0.62f, w - pad, h * 0.62f, unreadLinePaint);

            String s = TextUtils.ellipsize(sender, unreadSenderPaint,
                    w - pad * 2, TextUtils.TruncateAt.END).toString();
            c.drawText(s, pad, h * 0.72f, unreadSenderPaint);

            String m = TextUtils.ellipsize(msg, unreadMsgPaint,
                    w - pad * 2, TextUtils.TruncateAt.END).toString();
            c.drawText(m, pad, h * 0.82f, unreadMsgPaint);
        }
    }

    /** 纯色背面：应用名 + 装饰线 + 副信息，左对齐贴底，WP 直角风格 */
    private void drawBackPanel(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (backUnread && unreadCount > 0) {
            drawUnreadPanel(c);
            return;
        }
        if (backShipping) {
            drawShippingPanel(c);
            return;
        }

        // 定制素材磁贴：背面也铺同一张素材（压暗一层保证文字可读），不再只剩纯色块。
        // 播放中的媒体背面（backMedia）与无素材磁贴仍走原样式。
        boolean artBack = customArt && icon != null && !icon.isRecycled() && !backMedia;
        if (artBack) {
            drawCover(c);   // 素材原样铺满，不压暗（用户要求保持原始亮度）
        }

        boolean light = !artBack && (lightSkin || isLightColor(tileColor != 0 ? tileColor : accent));
        int fg = moonSkin ? 0xFFEAF3FF : (ronovaSkin ? 0xFFFFF1C4 : (light ? 0xE0000000 : 0xF5FFFFFF));
        int fgDim = moonSkin ? 0xFF9FC3EE : (ronovaSkin ? 0xFFD9B27A : (light ? 0x8A000000 : 0x99FFFFFF));
        int line = moonSkin ? 0x667FB8F0 : (ronovaSkin ? 0x2ED9A441 : (light ? 0x33000000 : 0x40FFFFFF));

        float pad = Math.max(10 * dens, Math.min(w, h) * 0.075f);

        // 媒体模式：右侧封面 + 左侧标题/艺术家（整体垂直居中）
        if (backMedia && backArt != null && !backArt.isRecycled()) {
            float artSize = Math.min(h - pad * 2, w * 0.36f);
            float artLeft = w - pad - artSize;
            backArtRect.set(artLeft, (h - artSize) / 2f, artLeft + artSize, (h + artSize) / 2f);
            backArtClip.reset();
            float r = Math.max(2f * dens, artSize * 0.02f);
            backArtClip.addRoundRect(backArtRect, r, r, android.graphics.Path.Direction.CW);
            c.save();
            c.clipPath(backArtClip);
            drawCenterCrop(c, backArt, backArtRect, backArtSrc);
            c.restore();

            float textMaxW = artLeft - pad * 2;
            float titleSize = Math.min(w, h) * 0.115f;
            float subSize = titleSize * 0.52f;
            backTitlePaint.setTextSize(titleSize);
            backTitlePaint.setColor(fg);
            backTitlePaint.setTypeface(ronovaSkin || moonSkin ? Typeface.create("serif", Typeface.NORMAL) : Typeface.DEFAULT);
            backSubPaint.setTextSize(subSize);
            backSubPaint.setColor(fgDim);
            backSubPaint.setTypeface(Typeface.DEFAULT);

            float blockH = titleSize * 1.15f + subSize * 1.7f;
            float titleBase = (h - blockH) / 2f + titleSize;
            float subBase = titleBase + subSize * 1.75f;

            String t = TextUtils.ellipsize(backTitle, backTitlePaint,
                    textMaxW, TextUtils.TruncateAt.END).toString();
            c.drawText(t, pad, titleBase, backTitlePaint);

            String sub = backSub.isEmpty() ? (backPlaying ? "播放中" : "已暂停")
                    : backSub + (backPlaying ? " · 播放中" : " · 已暂停");
            String s = TextUtils.ellipsize(sub, backSubPaint,
                    textMaxW, TextUtils.TruncateAt.END).toString();
            c.drawText(s, pad, subBase, backSubPaint);
            return;
        }

        // 普通模式：应用名 + 副信息，左对齐贴底
        float titleSize = Math.min(w, h) * (sz == SZ_WIDE ? 0.135f : 0.125f);
        float subSize = titleSize * 0.44f;

        backTitlePaint.setTextSize(titleSize);
        backTitlePaint.setColor(fg);
        backTitlePaint.setTypeface(ronovaSkin || moonSkin ? Typeface.create("serif", Typeface.NORMAL) : Typeface.DEFAULT);
        backSubPaint.setTextSize(subSize);
        backSubPaint.setColor(fgDim);
        backSubPaint.setTypeface(Typeface.DEFAULT);

        // 素材当背面时不再整块压暗：靠文字投影保证在任意亮度的素材上都可读
        if (artBack) {
            backTitlePaint.setShadowLayer(4f * dens, 0f, 2f * dens, 0xB3000000);
            backSubPaint.setShadowLayer(3f * dens, 0f, 1.5f * dens, 0xB3000000);
        } else {
            backTitlePaint.clearShadowLayer();
            backSubPaint.clearShadowLayer();
        }

        float subBase = h - pad;
        float titleBase = backSub.isEmpty() ? subBase
                : subBase - subSize * 1.6f;

        // 装饰短线：只在纯色背面做视觉锚点，素材背面不画
        float lineW = Math.min(w - pad * 2, titleSize * 2.4f);
        float lineY = titleBase - titleSize * 1.05f;
        if (!artBack && lineY > pad) {
            backLinePaint.setColor(line);
            backLinePaint.setStrokeWidth(Math.max(1.5f * dens, titleSize * 0.05f));
            c.drawLine(pad, lineY, pad + lineW, lineY, backLinePaint);
        }

        String t = TextUtils.ellipsize(backTitle, backTitlePaint,
                w - pad * 2, TextUtils.TruncateAt.END).toString();
        c.drawText(t, pad, titleBase, backTitlePaint);

        if (!backSub.isEmpty()) {
            String s = TextUtils.ellipsize(backSub, backSubPaint,
                    w - pad * 2, TextUtils.TruncateAt.END).toString();
            c.drawText(s, pad, subBase, backSubPaint);
        }
    }

    /** 购物物流背面：包裹标记 + 当前状态 + 承运商/运单 + 更新时间 */
    private void drawShippingPanel(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        boolean light = lightSkin || isLightColor(tileColor != 0 ? tileColor : accent);
        int fg = light ? 0xE0000000 : 0xF5FFFFFF;
        int dim = light ? 0x8A000000 : 0x99FFFFFF;
        int line = light ? 0x33000000 : 0x40FFFFFF;

        float pad = Math.max(9 * dens, Math.min(w, h) * 0.072f);
        float min = Math.min(w, h);
        float labelSize = Math.max(9 * dens, min * 0.060f);
        float box = labelSize * 1.06f;

        // 顶部：包裹图标 + 「物流 · App」，右上角更新时间
        drawShipBox(c, pad, pad, box, fg);
        backSubPaint.setTextSize(labelSize);
        backSubPaint.setColor(dim);
        backSubPaint.setTypeface(Typeface.DEFAULT);
        String tag = "物流" + (sz != SZ_SMALL && !shipApp.isEmpty() ? " · " + shipApp : "");
        String tagFit = TextUtils.ellipsize(tag, backSubPaint,
                Math.max(1, w - pad * 2 - box - 6 * dens), TextUtils.TruncateAt.END).toString();
        c.drawText(tagFit, pad + box + 6 * dens, pad + box * 0.80f, backSubPaint);

        String time = shipTimeText(shipTime);
        if (!time.isEmpty()) {
            float tw = backSubPaint.measureText(time);
            c.drawText(time, w - pad - tw, pad + box * 0.80f, backSubPaint);
        }

        // 主状态：按长度收字号，避免「预计今天送达」被截成省略号
        float statusSize = min * (sz == SZ_SMALL ? 0.20f : 0.145f);
        if (!shipStatus.isEmpty()) {
            statusSize = Math.min(statusSize, (w - pad * 2) / shipStatus.length() * 0.96f);
        }
        statusSize = Math.max(12 * dens, statusSize);
        backTitlePaint.setTextSize(statusSize);
        backTitlePaint.setColor(fg);
        backTitlePaint.setTypeface(Typeface.DEFAULT_BOLD);
        String statusFit = TextUtils.ellipsize(shipStatus, backTitlePaint,
                w - pad * 2, TextUtils.TruncateAt.END).toString();
        float statusBase = h * 0.57f;
        c.drawText(statusFit, pad, statusBase, backTitlePaint);

        // 分隔线 + 承运商 / 运单号
        float detailSize = Math.max(10 * dens, min * 0.052f);
        float lineY = h - pad - detailSize * 1.65f;
        if (lineY > statusBase + statusSize * 0.35f) {
            backLinePaint.setStyle(Paint.Style.STROKE);
            backLinePaint.setColor(line);
            backLinePaint.setStrokeWidth(Math.max(1.2f * dens, min * 0.003f));
            c.drawLine(pad, lineY, w - pad, lineY, backLinePaint);
        }
        if (!shipDetail.isEmpty()) {
            backSubPaint.setTextSize(detailSize);
            backSubPaint.setColor(dim);
            backSubPaint.setTypeface(Typeface.DEFAULT);
            String detailFit = TextUtils.ellipsize(shipDetail, backSubPaint,
                    w - pad * 2, TextUtils.TruncateAt.END).toString();
            c.drawText(detailFit, pad, h - pad, backSubPaint);
        }
    }

    /** 简单包裹盒：一个圆角盒 + 封口线，和物流语义直接对应 */
    private void drawShipBox(Canvas c, float x, float y, float s, int color) {
        backLinePaint.setStyle(Paint.Style.STROKE);
        backLinePaint.setColor(color);
        backLinePaint.setStrokeWidth(Math.max(1.4f * dens, s * 0.065f));
        float r = s * 0.12f;
        c.drawRoundRect(x, y + s * 0.16f, x + s, y + s * 0.84f, r, r, backLinePaint);
        c.drawLine(x, y + s * 0.40f, x + s, y + s * 0.40f, backLinePaint);
        c.drawLine(x + s * 0.50f, y + s * 0.16f, x + s * 0.50f, y + s * 0.40f, backLinePaint);
    }

    private String shipTimeText(long t) {
        if (t <= 0) return "";
        java.util.Calendar now = java.util.Calendar.getInstance();
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(t);
        String hm = String.format(java.util.Locale.US, "%02d:%02d",
                c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE));
        if (now.get(java.util.Calendar.YEAR) == c.get(java.util.Calendar.YEAR)
                && now.get(java.util.Calendar.DAY_OF_YEAR) == c.get(java.util.Calendar.DAY_OF_YEAR)) {
            return "今天 " + hm;
        }
        now.add(java.util.Calendar.DAY_OF_YEAR, -1);
        if (now.get(java.util.Calendar.YEAR) == c.get(java.util.Calendar.YEAR)
                && now.get(java.util.Calendar.DAY_OF_YEAR) == c.get(java.util.Calendar.DAY_OF_YEAR)) {
            return "昨天 " + hm;
        }
        return String.format(java.util.Locale.US, "%d月%d日",
                c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH));
    }

    /** 正面完整播放界面：封面 + 标题/艺术家 + 上一曲/播放/下一曲 + 进度条 + 呼吸动效
     *  仅 2×2 / 4×2 生效（setNowPlaying 已过滤）；所有按钮/进度矩形在此记录供命中 */
    private void drawPlayerUI(Canvas c) {
        if (ronovaSkin) { drawRonovaPlayer(c); return; }
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        // 背景：纯色（磁贴主色压暗），不用封面模糊底——用户要求纯色状态，视觉更干净统一
        boolean artOk = npArt != null && !npArt.isRecycled();
        c.drawColor((lightSkin || candySkin) ? 0xFFFFFFFF : backColorOf(tileColor != 0 ? tileColor : accent));
        if (lightSkin || candySkin) {
            npTitlePaint.setColor(0xFF0F172A);
            npSubPaint.setColor(0xFF55657D);
            npGlyphPaint.setColor(0xFF0F172A);
            npPlayCirclePaint.setColor(0x140F172A);
        } else if (pixelSkin) {
            c.drawColor(0xFF151528);
            npTitlePaint.setColor(0xFFE9E6FF);
            npSubPaint.setColor(0xFFA09CC8);
            npGlyphPaint.setColor(0xFF22E1FF);
            npPlayCirclePaint.setColor(0x3322E1FF);
        }

        float pad = Math.max(9 * dens, Math.min(w, h) * 0.055f);
        float ctrlR = Math.min(w, h) * 0.105f;   // 控制按钮圆半径
        float ctrlY;                              // 按钮中心 y
        float progY;                              // 进度条中心 y
        float coverX, coverY, coverSize;          // 封面位置尺寸
        float textX, textTop, textMaxW;

        // 字号提到布局计算之前：2×2 要先按底部文字区高度反推封面能占多高
        float titleSize = Math.max(11 * dens, Math.min(w, h) * (sz == SZ_WIDE ? 0.085f : 0.070f));
        float subSize = Math.max(9 * dens, titleSize * 0.66f);

        if (sz == SZ_WIDE) {
            // 4×2：左侧封面（正方形），右侧文字 + 按钮 + 进度
            coverSize = Math.min(h - pad * 2, w * 0.42f);
            coverX = pad;
            coverY = (h - coverSize) / 2f;
            textX = coverX + coverSize + pad * 1.4f;
            textTop = pad + 6 * dens;
            textMaxW = w - textX - pad;
            ctrlY = h - pad - ctrlR * 1.15f;
            progY = ctrlY - ctrlR - pad * 0.7f;
        } else {
            // 2×2：上下布局 —— 封面在上（正方形、水平居中），标题 / 艺术家 / 进度条 / 按钮在下。
            // 正方形磁贴左右分栏太窄：标题只能露两三个字、按钮挤成一团，
            // 上下布局才是音乐播放器的惯用形态，文字也能占满整幅宽度。
            float innerW = w - pad * 2;
            float innerH = h - pad * 2;
            ctrlR = Math.min(w, h) * 0.068f;

            float barH = 4 * dens;
            float gapAfterSub = Math.max(6 * dens, pad * 0.45f);
            float gapAfterBar = Math.max(7 * dens, pad * 0.5f);
            // 底部文字区总高：标题 + 艺术家 + 间隔 + 进度条 + 间隔 + 按钮直径
            float textBlockH = titleSize + subSize * 1.35f
                    + gapAfterSub + barH + gapAfterBar + ctrlR * 2f;
            float gapCoverText = Math.max(7 * dens, pad * 0.55f);
            // 封面吃掉剩下的高度（不超过整幅宽度），居中摆
            coverSize = Math.min(innerW, innerH - textBlockH - gapCoverText);
            coverX = (w - coverSize) / 2f;
            coverY = pad;
            textX = pad;
            textMaxW = innerW;
            textTop = coverY + coverSize + gapCoverText;
            progY = textTop + titleSize + subSize * 1.35f + gapAfterSub + barH / 2f;
            ctrlY = textTop + textBlockH - ctrlR;
        }

        // 封面：按原图比例裁切填满方框，不做拉伸，也不做呼吸缩放
        if (artOk) {
            npArtRect.set(coverX, coverY, coverX + coverSize, coverY + coverSize);
            npArtClip.reset();
            float r = Math.max(3 * dens, coverSize * 0.045f);
            npArtClip.addRoundRect(npArtRect, r, r, android.graphics.Path.Direction.CW);
            c.save();
            c.clipPath(npArtClip);
            drawCenterCrop(c, npArt, npArtRect, npArtSrc);
            c.restore();
        } else {
            // 没有封面（很多视频 App 的 MediaSession 只给标题不给 art）：
            // 画一个圆角垫底方块 + 居中的应用图标，别留一大片空白让人以为没生效
            npArtRect.set(coverX, coverY, coverX + coverSize, coverY + coverSize);
            float r = Math.max(3 * dens, coverSize * 0.045f);
            npCoverFallbackPaint.setColor((lightSkin || candySkin) ? 0x140F172A : (pixelSkin ? 0x3322E1FF : 0x38FFFFFF));
            c.drawRoundRect(npArtRect, r, r, npCoverFallbackPaint);
            if (icon != null && !icon.isRecycled()) {
                float is = coverSize * 0.52f;
                float il = coverX + (coverSize - is) / 2f;
                float it = coverY + (coverSize - is) / 2f;
                c.drawBitmap(icon, null, new RectF(il, it, il + is, it + is), npCoverIconPaint);
            }
        }

        // 标题 + 艺术家（字号在布局阶段已算好，见 drawPlayerUI 开头）
        npTitlePaint.setTextSize(titleSize);
        npSubPaint.setTextSize(subSize);
        // 2×2 上下布局时封面居中，文字也跟着居中才对称；4×2 仍左对齐贴着封面右侧
        boolean centerText = sz != SZ_WIDE;
        if (centerText) {
            npTitlePaint.setTextAlign(Paint.Align.CENTER);
            npSubPaint.setTextAlign(Paint.Align.CENTER);
        }
        float textCx = textX + textMaxW / 2f;
        float tx = centerText ? textCx : textX;
        String t = TextUtils.ellipsize(npTitle, npTitlePaint, textMaxW, TextUtils.TruncateAt.END).toString();
        c.drawText(t, tx, textTop + titleSize, npTitlePaint);
        String sub = npArtist.isEmpty() ? "未知艺术家" : npArtist;
        c.drawText(TextUtils.ellipsize(sub, npSubPaint, textMaxW, TextUtils.TruncateAt.END).toString(),
                tx, textTop + titleSize + subSize * 1.35f, npSubPaint);
        npTitlePaint.setTextAlign(Paint.Align.LEFT);
        npSubPaint.setTextAlign(Paint.Align.LEFT);

        // 进度条：位置在布局阶段算好（4×2 贴按钮上方 / 2×2 按整组居中分配）
        progressBar.set(textX, progY - 2 * dens, textX + textMaxW, progY + 2 * dens);
        npBarPaint.setColor((lightSkin || candySkin) ? 0x220F172A : (pixelSkin ? 0x4422E1FF : 0x55FFFFFF));
        c.drawRoundRect(progressBar, 2 * dens, 2 * dens, npBarPaint);
        // 很多视频 App（如哔哩哔哩）不报 METADATA_KEY_DURATION，npProgress 恒为 0，
        // 进度条就成了一条死灰线。播放中但总时长未知时画一条流动的播放指示，别让人以为是空的。
        boolean progUnknown = npPlaying && npProgress <= 0f;
        if (npProgress > 0) {
            RectF done = new RectF(progressBar.left, progressBar.top,
                    progressBar.left + progressBar.width() * npProgress, progressBar.bottom);
            npProgPaint.setColor((lightSkin || candySkin) ? 0xFF2457F5 : (pixelSkin ? 0xFF22E1FF : ACCENT_PLAYER));
            c.drawRoundRect(done, 2 * dens, 2 * dens, npProgPaint);
        } else if (progUnknown) {
            // 一段约占 22% 的游标，用脉冲相位做左右往复，表示"正在播放但进度未知"
            float segW = progressBar.width() * 0.22f;
            float travel = progressBar.width() - segW;
            float phase = npPulse <= 0.5f ? npPulse * 2f : (1f - npPulse) * 2f;
            RectF seg = new RectF(progressBar.left + travel * phase, progressBar.top,
                    progressBar.left + travel * phase + segW, progressBar.bottom);
            npProgPaint.setColor((lightSkin || candySkin) ? 0xFF2457F5 : (pixelSkin ? 0xFF22E1FF : ACCENT_PLAYER));
            c.drawRoundRect(seg, 2 * dens, 2 * dens, npProgPaint);
        }

        // 三个控制按钮：上一曲 / 播放暂停 / 下一曲，水平均分在文本区
        float gap = textMaxW / 3f;
        float cx1 = textX + gap * 0.5f;
        float cx2 = textX + gap * 1.5f;
        float cx3 = textX + gap * 2.5f;
        btnPrev.set(cx1 - ctrlR, ctrlY - ctrlR, cx1 + ctrlR, ctrlY + ctrlR);
        btnPlay.set(cx2 - ctrlR, ctrlY - ctrlR, cx2 + ctrlR, ctrlY + ctrlR);
        btnNext.set(cx3 - ctrlR, ctrlY - ctrlR, cx3 + ctrlR, ctrlY + ctrlR);

        // 播放按钮：播放中带脉冲光晕
        if (npPlaying && npPulse > 0) {
            int a = (int) (0x35 * (1 - npPulse));
            npPlayBgPaint.setColor((a << 24) | 0xFFFFFF);
            c.drawCircle(cx2, ctrlY, ctrlR * (1f + 0.35f * npPulse), npPlayBgPaint);
        }
        c.drawCircle(cx2, ctrlY, ctrlR * 0.92f, npPlayCirclePaint);

        // 画图标：上一曲 ◀◀ / 播放 ▶ 或 暂停 ❚❚ / 下一曲 ▶▶
        npGlyphPaint.setColor(sk(0xFFFFFFFF));
        npGlyphPaint.setTextAlign(Paint.Align.CENTER);
        float glyph = ctrlR * 0.92f;
        npGlyphPaint.setTextSize(glyph);
        Paint.FontMetrics fm = npGlyphPaint.getFontMetrics();
        float gy = ctrlY - (fm.ascent + fm.descent) / 2f;
        c.drawText("◀◀", cx1, gy, npGlyphPaint);
        c.drawText(npPlaying ? "❚❚" : "▶", cx2, gy, npGlyphPaint);
        c.drawText("▶▶", cx3, gy, npGlyphPaint);
        npGlyphPaint.setTextAlign(Paint.Align.LEFT);
    }

    /** 背面底色：主色压暗到 ~34% 亮度，比原色沉稳、又保留同色系（避免素材边缘灰把整块带灰） */
    private static int backColorOf(int c) {
        float f = 0.34f;
        return 0xFF000000
                | (Math.round(Color.red(c) * f) << 16)
                | (Math.round(Color.green(c) * f) << 8)
                | Math.round(Color.blue(c) * f);
    }

    /** 底色是否偏亮：决定背面文字用深色还是浅色 */
    private static boolean isLightColor(int c) {
        return (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000 > 165;
    }

    /** 设置 4×2 定制动画；drawable 为 null 则用静态 icon */
    public void setAnimDrawable(Drawable d) {
        if (animDrawable == d) return;
        if (animDrawable instanceof android.graphics.drawable.Animatable) {
            ((android.graphics.drawable.Animatable) animDrawable).stop();
        }
        animDrawable = d;
        animRunning = false;
        if (d instanceof Animatable2 && android.os.Build.VERSION.SDK_INT >= 23) {
            ((Animatable2) d).registerAnimationCallback(new Animatable2.AnimationCallback() {
                @Override public void onAnimationEnd(Drawable dr) {
                    // animated WebP 设了 loop=0（无限循环），这里仅为保险：重播
                    if (animRunning && dr instanceof android.graphics.drawable.Animatable) {
                        ((android.graphics.drawable.Animatable) dr).start();
                    }
                }
            });
        }
        invalidate();
    }

    /** 只在桌面态、有动画时调用；编辑态/离屏调 false 停止解码省性能 */
    public void setAnimPlaying(boolean play) {
        if (animDrawable == null || animRunning == play) return;
        animRunning = play;
        if (animDrawable instanceof android.graphics.drawable.Animatable) {
            android.graphics.drawable.Animatable a =
                    (android.graphics.drawable.Animatable) animDrawable;
            if (play) a.start(); else a.stop();
        }
        invalidate();
    }

    /** 图标铺满整块磁贴（WP 的图片磁贴做法） */
    public void setFullBleed(boolean b) {
        fullBleed = b;
        invalidate();
    }

    /** 设置图标适配样式；在 setIcon 之后调用即可 */
    public void setIconStyle(int style) {
        iconStyle = style;
        invalidate();
    }

    /** 虹彩卡面下缘裁切：米哈游图标底部 miHoYo 条在 no-frame 方案下会变成深色底角 */
    public void setHoloBottomCrop(float crop) {
        holoBottomCrop = Math.max(0f, Math.min(0.15f, crop));
        invalidate();
    }

    public int getIconStyle() {
        return iconStyle;
    }

    /** 标记定制整块素材：满铺渲染，永远不走宽磁贴的模糊底+居中 */
    public void setCustomArt(boolean on) { customArt = on; }

    /** 是否铺的是 assets 里的定制整块素材。有素材时「图标样式」不影响渲染，菜单里不该出现。 */
    public boolean isCustomArt() { return customArt; }

    public void setEditingMode(boolean on) {
        editingMode = on;
        updateWidgetState();
        updatePlayerAnim();
        updateDesignAnim();
        if (videoPath != null) setVideoPlaying(!on && !paused && !powerSaveMode);
        // AI 小组件：编辑态必须让 WebView 交出触摸，否则角色区域会把拖动手势吃掉，
        // 磁贴永远拖不动（用户报过「编辑态 AI 组件不能移动」）。点按交互在编辑态本来也该禁用。
        if (aiView != null) setAiTouchEnabled(!on);
        invalidate();
    }

    /** 开关 AI WebView 的触摸：编辑态关掉，让父磁贴能收到拖动。 */
    private void setAiTouchEnabled(boolean enabled) {
        if (aiView == null) return;
        try {
            aiView.setEnabled(enabled);
            // WebView 内部有自己的一套事件分发，光 setEnabled 不够：
            // 还要把它的触摸监听换成「编辑态直接不吃」的版本。
            aiView.setOnTouchListener(enabled ? null : (v, e) -> true);
            aiView.setClickable(enabled);
            aiView.setFocusable(enabled);
            aiView.setFocusableInTouchMode(enabled);
            if (!enabled) aiView.clearFocus();
        } catch (Throwable ignored) { Logs.once("TileView.java:2079", ignored); }
    }

    /** 系统省电：暂停设计磁贴重绘、播放器脉冲与视频解码；不改变布局和数据 */
    public void setPowerSave(boolean on) {
        if (powerSaveMode == on) return;
        powerSaveMode = on;
        if (on) setVideoPlaying(false);
        updateDesignAnim();
        updatePlayerAnim();
        updateCbIdleAnim();
        invalidate();
    }

    /**
     * 应用整体暂停（进后台/销毁）：停掉所有无限动画、待执行的视频启动与解码。
     * 与编辑态/省电互相独立；恢复时按当前状态重新求值，不丢用户的播放意图。
     */
    public void setPaused(boolean p) {
        if (paused == p) return;
        paused = p;
        if (p) {
            videoWantedBeforePause = videoWantPlay;
            setVideoPlaying(false);
            setAnimPlaying(false);
            stopAnims();
        } else if (videoWantedBeforePause && !powerSaveMode && !editingMode) {
            videoWantedBeforePause = false;
            setVideoPlaying(true);
        }
        updateDesignAnim();
        updatePlayerAnim();
        if (showBack) updateBackAnim();
        invalidate();
    }

    /** 取消所有循环/过渡动画与待执行的视频启动（只动动画，不碰数据） */
    private void stopAnims() {
        if (designAnim != null) { designAnim.cancel(); designAnim = null; designPhase = 0f; }
        if (npAnim != null) { npAnim.cancel(); npAnim = null; npPulse = 0f; }
        if (cbAnim != null) { cbAnim.cancel(); cbAnim = null; }
        if (cbIdleAnim != null) { cbIdleAnim.cancel(); cbIdleAnim = null; cbPhase = 0f; }
        if (transAnim != null) { transAnim.cancel(); transAnim = null; }
        removeCallbacks(videoStartRunnable);
    }

    public void setLocked(boolean on) {
        locked = on;
        invalidate();
    }

    /** 右上角锁按钮的命中区域（只在编辑态有效） */
    public boolean lockHit(float x, float y) {
        return editingMode && lockBtn.contains(x, y);
    }

    public void setDimmed(boolean d) {
        dimmed = d;
        invalidate();
    }

    public void setSelectedTile(boolean s) {
        selected = s;
        invalidate();
    }

    public void setBadge(int b) {
        badge = b;
        invalidate();
    }

    private void applySize() {
        float d = getResources().getDisplayMetrics().density;
        switch (sz) {
            case SZ_SMALL:
                padL = 0; padT = 0; padB = 0;
                namePaint.setTextSize(13 * d);
                bigPaint.setTextSize(24 * d);
                break;
            case SZ_WIDE:
                padL = 13 * d; padT = 11 * d; padB = 11 * d;
                namePaint.setTextSize(13.5f * d);
                bigPaint.setTextSize(44 * d);
                break;
            default:
                padL = 11 * d; padT = 10 * d; padB = 10 * d;
                namePaint.setTextSize(13 * d);
                bigPaint.setTextSize(33 * d);
                break;
        }
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        float d = getResources().getDisplayMetrics().density;
        float iconSize = (sz == SZ_SMALL ? 50 : (sz == SZ_WIDE ? 40 : 52)) * d;
        if (sz == SZ_SMALL) {
            int cx = w / 2, cy = h / 2;
            iconRect.set((int) (cx - iconSize / 2), (int) (cy - iconSize / 2),
                    (int) (cx + iconSize / 2), (int) (cy + iconSize / 2));
        } else {
            iconRect.set((int) padL, (int) padT, (int) (padL + iconSize), (int) (padT + iconSize));
        }
        nameBaseline = h - padB - namePaint.descent();
        buildScrim();
        applyVideoTransform();
    }

    // ================= 视频磁贴：TextureView 真播放（只解视频轨，不走音频） =================
    private String videoPath;
    private TextureView videoView;
    private AiLive2DView aiView;
    /** attachTileEvents 挂进来的触摸监听；编辑态下 AI 磁贴绕开 WebView 直接喂它 */
    private android.view.View.OnTouchListener tapListener;
    private android.media.MediaExtractor videoExtractor;
    private android.media.MediaCodec videoCodec;
    private android.view.Surface videoSurface;
    private Thread videoThread;
    /** 代际号：每次释放/重启解码器 +1，旧线程发现自己过期后不再碰 Surface */
    private volatile int videoGen = 0;
    private volatile boolean videoQuit = false;
    private volatile boolean videoWantPlay = true;   // 默认播放，可在设置里关掉
    private boolean videoSurfaceReady = false;
    private int videoTexW = 0, videoTexH = 0;
    // 首次启动延迟 2.6 秒再解码：ZUI 在应用启动那一瞬扫"是否在用硬解"来判游戏，
    // 错开这个窗口就不会切杜比、不弹「全景声响」。这个保护窗口按进程计算一次，
    // 之后新增/重建的视频磁贴不再重新等 2.6 秒，回到桌面就能直接播。
    private static final long VIDEO_START_GUARD_MS = 2600L;
    private static long videoAppStartMs = android.os.SystemClock.elapsedRealtime();
    private final Runnable videoStartRunnable = new Runnable() {
        @Override public void run() {
            ensureVideoView();
            openVideo();
        }
    };

    /** 安排播放：启动保护窗口内延迟，窗口外立即挂载并开播 */
    private void scheduleVideoStart() {
        removeCallbacks(videoStartRunnable);
        long remaining = VIDEO_START_GUARD_MS
                - (android.os.SystemClock.elapsedRealtime() - videoAppStartMs);
        if (remaining <= 0) {
            ensureVideoView();
            openVideo();
        } else {
            postDelayed(videoStartRunnable, remaining);
        }
    }

    /** 设为视频磁贴；传 null 取消。视频铺满磁贴、循环播放 */
    public void setVideoPath(String path) {
        boolean same = path == null ? videoPath == null : path.equals(videoPath);
        videoPath = path;
        if (same) return;
        if (path == null) {
            releaseVideo();
            if (videoView != null) { removeView(videoView); videoView = null; }
            videoTexW = videoTexH = 0;
        } else {
            icon = null;
            blurBmp = null;
            // 只有明确要播时才建解码器，否则磁贴就是一帧暗底 + 播放按钮
            if (videoWantPlay && !powerSaveMode) scheduleVideoStart();
        }
        invalidate();
    }

    public String getVideoPath() { return videoPath; }
    public boolean isVideo() { return videoPath != null; }
    /** 正在播放（或至少被点开过） */
    public boolean isVideoPlaying() { return videoPath != null && videoWantPlay; }

    /** 播放 / 停止（停止会释放解码器，回到封面） */
    public void setVideoPlaying(boolean on) {
        if (videoPath == null) return;
        if (on && powerSaveMode) return;
        boolean changed = videoWantPlay != on;
        videoWantPlay = on;
        if (on) {
            scheduleVideoStart();
        } else if (changed) {
            removeCallbacks(videoStartRunnable);
            releaseVideo();
            if (videoView != null) { removeView(videoView); videoView = null; }
        }
        invalidate();
    }

    private void ensureVideoView() {
        if (videoView != null) return;
        videoView = new TextureView(getContext());
        videoView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(android.graphics.SurfaceTexture st, int w, int h) {
                videoSurfaceReady = true;
                openVideo();
                applyVideoTransform();
            }
            @Override public void onSurfaceTextureSizeChanged(android.graphics.SurfaceTexture st, int w, int h) {
                applyVideoTransform();
            }
            @Override public boolean onSurfaceTextureDestroyed(android.graphics.SurfaceTexture st) {
                videoSurfaceReady = false;
                releaseVideo();
                return true;
            }
            @Override public void onSurfaceTextureUpdated(android.graphics.SurfaceTexture st) { }
        });
        videoView.setFocusable(false);
        videoView.setClickable(false);
        addView(videoView, 0, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private void openVideo() {
        if (videoPath == null || videoView == null || !videoSurfaceReady) return;
        if (videoThread != null && videoThread.isAlive()) {
            // 上一轮解码线程还没退干净，稍后再起
            postDelayed(this::openVideo, 150);
            return;
        }
        if (videoSurface == null) {
            android.graphics.SurfaceTexture st = videoView.getSurfaceTexture();
            if (st == null) return;
            videoSurface = new android.view.Surface(st);
        }
        videoQuit = false;
        final String path = videoPath;
        final int gen = ++videoGen;
        final android.view.Surface surf = videoSurface;
        videoThread = new Thread(() -> decodeLoop(path, gen, surf), "yohaku-tile-video");
        videoThread.start();
    }

    /**
     * 只解视频轨。MediaPlayer 即便 setVolume(0,0) 也会在 AudioService 注册一个播放器，
     * ZUI 的杜比服务看到后就弹「全景声响 已开启」——所以这里完全绕开音频。
     * 解码按 PTS 做帧节拍：否则 Surface 会拿到一帧就画一帧，视频看起来是快进的。
     */
    private void decodeLoop(String path, int gen, android.view.Surface surf) {
        android.media.MediaExtractor ex = null;
        android.media.MediaCodec codec = null;
        try {
            ex = new android.media.MediaExtractor();
            ex.setDataSource(path);
            int track = -1;
            String mime = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                android.media.MediaFormat f = ex.getTrackFormat(i);
                String m = f.getString(android.media.MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("video/")) { track = i; mime = m; break; }
            }
            if (track < 0 || mime == null) return;
            ex.selectTrack(track);
            android.media.MediaFormat fmt = ex.getTrackFormat(track);
            try {
                int w = fmt.getInteger(android.media.MediaFormat.KEY_WIDTH);
                int h = fmt.getInteger(android.media.MediaFormat.KEY_HEIGHT);
                videoTexW = w;
                videoTexH = h;
                post(this::applyVideoTransform);
            } catch (Exception ignored) { Logs.once("TileView.java:2341", ignored); }

            codec = android.media.MediaCodec.createDecoderByType(mime);
            if (videoQuit || gen != videoGen || surf == null) return;
            codec.configure(fmt, surf, null, 0);
            codec.start();
            videoExtractor = ex;
            videoCodec = codec;

            android.media.MediaCodec.BufferInfo info = new android.media.MediaCodec.BufferInfo();
            boolean inputDone = false;
            // 帧节拍：第一帧的 PTS 对应 frameClockNs，之后每帧按 PTS 差值定时释放。
            long frameClockNs = 0;
            long ptsBaseUs = 0;
            long pausedAtNs = 0;
            while (!videoQuit && gen == videoGen) {
                if (!videoWantPlay) {
                    if (pausedAtNs == 0) pausedAtNs = System.nanoTime();
                    try { Thread.sleep(40); } catch (Exception ignored) { Logs.once("TileView.java:2359", ignored); }
                    continue;
                }
                if (pausedAtNs != 0) {
                    // 暂停期间把节拍钟也停住，恢复后不会为了追进度而快放
                    if (frameClockNs > 0) frameClockNs += System.nanoTime() - pausedAtNs;
                    pausedAtNs = 0;
                }
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(8000);
                    if (inIdx >= 0) {
                        java.nio.ByteBuffer in = codec.getInputBuffer(inIdx);
                        int size = in == null ? -1 : ex.readSampleData(in, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0,
                                    android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 8000);
                if (gen != videoGen) break;   // 已经被释放/替换：不要再向旧 Surface 提交帧
                if (outIdx >= 0) {
                    boolean eos = (info.flags & android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    if (!eos && info.size != 0) {
                        if (frameClockNs == 0) {
                            ptsBaseUs = info.presentationTimeUs;
                            frameClockNs = System.nanoTime();
                        }
                        long targetNs = frameClockNs + (info.presentationTimeUs - ptsBaseUs) * 1000L;
                        while (!videoQuit && videoWantPlay && targetNs > System.nanoTime()) {
                            long leftMs = (targetNs - System.nanoTime()) / 1000000L;
                            try { Thread.sleep(leftMs > 20 ? 20 : (leftMs > 0 ? leftMs : 1)); }
                            catch (Exception ignored) { Logs.once("TileView.java:2395", ignored); }
                        }
                        if (!videoWantPlay) pausedAtNs = System.nanoTime();
                    }
                    codec.releaseOutputBuffer(outIdx, info.size != 0);
                    if (eos) {
                        // 循环：回到第一帧重新喂，节拍钟也重新起算
                        try { ex.seekTo(0, android.media.MediaExtractor.SEEK_TO_CLOSEST_SYNC); } catch (Exception ignored) { Logs.once("TileView.java:2402", ignored); }
                        try { codec.flush(); } catch (Exception ignored) { Logs.once("TileView.java:2403", ignored); }
                        inputDone = false;
                        frameClockNs = 0;
                        ptsBaseUs = 0;
                    }
                } else if (outIdx == android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    try {
                        android.media.MediaFormat of = codec.getOutputFormat();
                        int w = of.getInteger(android.media.MediaFormat.KEY_WIDTH);
                        int h = of.getInteger(android.media.MediaFormat.KEY_HEIGHT);
                        videoTexW = w;
                        videoTexH = h;
                        post(this::applyVideoTransform);
                    } catch (Exception ignored) { Logs.once("TileView.java:2416", ignored); }
                }
            }
        } catch (Exception ignored) { Logs.once("TileView.java:2419", ignored); } finally {
            if (codec != null) {
                try { codec.stop(); } catch (Exception ignored) { Logs.once("TileView.java:2422", ignored); }
                try { codec.release(); } catch (Exception ignored) { Logs.once("TileView.java:2423", ignored); }
            }
            if (ex != null) {
                try { ex.release(); } catch (Exception ignored) { Logs.once("TileView.java:2426", ignored); }
            }
            if (videoCodec == codec) videoCodec = null;
            if (videoExtractor == ex) videoExtractor = null;
            // Surface 由本线程释放：主线程只在没有解码线程时才直接释放，避免抢同一块内存
            try { surf.release(); } catch (Exception ignored) { Logs.once("TileView.java:2431", ignored); }
            if (gen == videoGen) { videoSurface = null; videoThread = null; }
        }
    }

    private void releaseVideo() {
        videoQuit = true;
        videoGen++;                              // 作废在跑的解码线程
        Thread t = videoThread;
        android.view.Surface s = videoSurface;
        videoSurface = null;
        videoExtractor = null;
        videoCodec = null;
        if (t == null || !t.isAlive()) {
            if (s != null) { try { s.release(); } catch (Exception ignored) { Logs.once("TileView.java:2445", ignored); } }
        }
        // 线程还活着：Surface 交给它的 finally 释放，这里不碰
    }

    /** centerCrop：视频铺满磁贴、不拉伸变形 */
    private void applyVideoTransform() {
        if (videoView == null || videoTexW <= 0 || videoTexH <= 0) return;
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float vr = videoTexW / (float) videoTexH;
        float tr = w / (float) h;
        android.graphics.Matrix m = new android.graphics.Matrix();
        if (vr > tr) {
            float s = vr / tr;
            m.setScale(s, 1f);
            m.postTranslate(-(w * (s - 1f)) / 2f, 0f);
        } else {
            float s = tr / vr;
            m.setScale(1f, s);
            m.postTranslate(0f, -(h * (s - 1f)) / 2f);
        }
        videoView.setTransform(m);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (videoPath != null && videoWantPlay) {
            scheduleVideoStart();
        }
        // 跨 buildBoard 复用的 AI WebView 重新挂回来时，编辑态要重新收起触摸
        if (aiView != null) setAiTouchEnabled(!editingMode);
    }

    @Override
    public void setOnTouchListener(android.view.View.OnTouchListener l) {
        tapListener = l;   // 记一份，编辑态下 AI 磁贴要直接用它（见 dispatchTouchEvent）
        super.setOnTouchListener(l);
    }

    /**
     * 编辑态把触摸全部自己接管，不下发给子 View。
     *
     * AI 小组件的角色是 WebView 画的，它内部的事件分发比普通 View 顽固：只 setEnabled(false)
     * 或换 OnTouchListener 都不够可靠，手势仍可能被它消费掉，磁贴就拖不动。
     * 编辑态本来也不需要角色响应点按，所以直接跳过子 View 分发，改喂给 tapListener
     * （MainActivity 的 attachTileEvents 挂上，负责拖动）。
     */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (editingMode && aiView != null) {
            if (tapListener != null && tapListener.onTouch(this, ev)) return true;
            return true;   // 编辑态吃掉，避免事件漏到 WebView
        }
        return super.dispatchTouchEvent(ev);
    }

    /** 视频磁贴的选中框/锁角标要压在视频画面上，否则会被 TextureView 挡住 */
    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (kind == KIND_AI) {
            if (editingMode) drawChrome(canvas);
            return;
        }
        if (kind == KIND_PIC && videoPath != null) drawChrome(canvas);
        if (kind == KIND_WIDGET) drawChrome(canvas);   // 选中框/编辑遮罩要盖在 RemoteViews 上
        // 应用背面组件：也要把选中框/编辑遮罩盖在 RemoteViews 上
        if (widgetOnBack && widgetView != null && showBack) drawChrome(canvas);
    }

    /** 视频磁贴未播放时的封面：半透明圆 + 播放三角 */
    private void drawVideoIdle(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        Paint p = new Paint();
        p.setAntiAlias(true);
        float r = Math.min(w, h) * 0.135f;
        p.setColor(sk(0x59000000));
        c.drawCircle(w / 2f, h / 2f, r, p);
        p.setColor(sk(0xE8FFFFFF));
        android.graphics.Path tri = new android.graphics.Path();
        float s = r * 0.60f;
        float bx = w / 2f - s * 0.42f, by = h / 2f;
        tri.moveTo(bx, by - s);
        tri.lineTo(bx, by + s);
        tri.lineTo(bx + s * 1.55f, by);
        tri.close();
        c.drawPath(tri, p);
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnims();
        releaseVideo();
        // 注意：AI 的 WebView 故意不在这里 destroy()。
        // buildBoard() 每次都会 removeAllViews()，而 WebView 一旦销毁就要重新起沙箱进程
        // 并重新解析 15.7MB 的 Live2D 模型（平板实测冷加载 ~1s，回桌面每次都要付一遍）。
        // 真正的销毁交给 MainActivity 在 onDestroy 里显式调 ai.destroy()。
        if (aiView != null) removeView(aiView);   // 只是摘下来，实例仍被 MainActivity 持有
        super.onDetachedFromWindow();
    }

    /** 防御性修复：动画或旧布局可能把文字画笔 alpha 留在 0，导致磁贴“有色块有图标但没字”。
     *  每次绘制前把彻底透明的文字画笔画回可见，正常半透明文字（如浅灰副标题）不受影响。 */
    private void repairTextPaints() {
        // 这个数组原来在方法里 new：每帧 × 每块磁贴 × 20 个元素，滚一屏就是几十次分配，
        // 属于典型的 onDraw 分配（会喂给 GC、造成掉帧）。它只是画笔引用表，内容恒定，
        // 放进字段只建一次即可，行为完全不变。
        if (textPaintRefs == null) {
            textPaintRefs = new TextPaint[]{
                    namePaint, bigPaint, smallPaint, badgePaint, infoPaint, digitPaint,
                    battPctPaint, battSmallPaint, backTitlePaint, backSubPaint,
                    calTitlePaint, calSmallPaint, calNumPaint,
                    npTitlePaint, npSubPaint, unreadCountPaint, unreadLabelPaint,
                    unreadSenderPaint, unreadMsgPaint, cbBig, cbSmall
            };
        }
        TextPaint[] paints = textPaintRefs;
        for (TextPaint p : paints) {
            if (p.getAlpha() < 3) p.setAlpha(255);
            if (p.getColor() == 0) p.setColor(sk(0xFFFFFFFF));
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        // AI 小组件只由 WebView 画角色，磁贴本身完全透明；编辑态只补选中框。
        if (kind == KIND_AI) {
            if (editingMode) drawChrome(c);
            return;
        }
        repairTextPaints();
        c.clipRect(0, 0, getWidth(), getHeight());
        candyShellDrawn = false;
        boolean candyClip = candySkin && kind != KIND_WIDGET;
        if (candyClip) {
            float cr = Math.min(candyRadius, Math.min(getWidth(), getHeight()) * 0.30f);
            candyClipPath.reset();
            candyClipPath.addRoundRect(0, 0, getWidth(), getHeight(), cr, cr, Path.Direction.CW);
            c.clipPath(candyClipPath);
        }
        whiteBase = (lightSkin || candySkin) && !customArt && kind != KIND_PIC && kind != KIND_WIDGET;
        if (pixelSkin && !customArt && kind != KIND_PIC && kind != KIND_WIDGET) whiteBase = false;
        if (candySkin && whiteBase) updateCandyPalette();
        if (whiteBase != lastWhiteBase) { lastWhiteBase = whiteBase; applySkinDefaults(); }
        if (candySkin && whiteBase) {
            // 有些缺图标/特殊来源的磁贴会走独立文字路径，统一压回可可色，避免白字落在浅糖壳上
            namePaint.setColor(candyInk);
            bigPaint.setColor(candyInk);
            smallPaint.setColor(candySub);
            infoPaint.setColor(candySub);
        }
        if (lightSkin) {
            int bg = customArt ? (tileColor != 0 ? tileColor : accent)
                    : (whiteBase ? 0xFFFFFFFF : (tileColor != 0 ? tileColor : accent));
            infoInk = isLightColor(bg) ? 0xFF0F172A : 0xFFFFFFFF;
        } else {
            infoInk = 0xFFFFFFFF;
        }
        boolean ronovaGlass = ronovaSkin && kind != KIND_WIDGET && kind != KIND_AI && kind != KIND_PIC
                && (!customArt || design != DESIGN_NONE || kind == KIND_BATTERY)
                && !(widgetOnBack && showBack && backWidgetBg != 0);
        boolean moonGlass = moonSkin && kind != KIND_WIDGET && kind != KIND_AI && kind != KIND_PIC
                && (!customArt || design != DESIGN_NONE || kind == KIND_BATTERY)
                && !(widgetOnBack && showBack && backWidgetBg != 0);
        int baseColor = kind == KIND_WIDGET ? Color.TRANSPARENT
                : ((ronovaGlass || moonGlass)
                    ? Color.TRANSPARENT
                    : (widgetOnBack && showBack
                    ? (whiteBase ? 0xFFFFFFFF : backColorOf(tileColor != 0 ? tileColor : accent))
                    : (whiteBase ? 0xFFFFFFFF : (pixelSkin ? 0xFF151528 : (tileColor != 0 ? tileColor : accent)))));
        if (widgetOnBack && showBack && backWidgetBg != 0) baseColor = backWidgetBg;
        // 背面不走「图标边缘色」（星铁素材边缘是浅灰，整块会发灰），改用主色加深，同色系更沉稳
        boolean backPanel = showBack && kind == KIND_APP && !backTitle.isEmpty();
        boolean candyShell = candySkin && whiteBase && kind != KIND_VPN
                && !(widgetOnBack && showBack && backWidgetBg != 0);
        if (candyShell) {
            // 设计磁贴保留奶油底，普通应用磁贴按名称分配糖果口味
            drawCandyShell(c, design == DESIGN_NONE || design == DESIGN_WEATHER
                    || design == DESIGN_CLOCK || kind == KIND_BATTERY);
            candyShellDrawn = true;
            infoInk = candyInk;
        } else {
            c.drawColor(baseColor);   // 背面也用原色，全磁贴取消暗色处理
        }
        if (isPressed() && !ronovaGlass && !moonGlass) c.drawRect(0, 0, getWidth(), getHeight(), pressPaint);

        // RONOVA v7「绯雾玻璃」：整块磨砂玻璃底 + 圆角裁切内容 + 统一细描边
        if (ronovaGlass) {
            drawRonovaGlass(c);
            float rr = ronovaRadius(getWidth(), getHeight());
            rnPath.reset();
            rnPath.addRoundRect(0, 0, getWidth(), getHeight(), rr, rr, Path.Direction.CW);
            int saveRn = c.save();
            c.clipPath(rnPath);
            if (isPressed()) c.drawRect(0, 0, getWidth(), getHeight(), pressPaint);
            drawRonovaContent(c);
            c.restoreToCount(saveRn);
            drawChrome(c);
            return;
        }

        // 空月之歌 MOON：靛蓝玻璃底 + 银蓝细描边 + 圆角裁切 + 月相/星轨内容
        if (moonGlass) {
            MoonArt.drawGlass(c, this);
            float rr = moonRadius(getWidth(), getHeight());
            rnPath.reset();
            rnPath.addRoundRect(0, 0, getWidth(), getHeight(), rr, rr, Path.Direction.CW);
            int saveMn = c.save();
            c.clipPath(rnPath);
            if (isPressed()) c.drawRect(0, 0, getWidth(), getHeight(), pressPaint);
            MoonArt.drawContent(c, this);
            c.restoreToCount(saveMn);
            drawChrome(c);
            return;
        }

        // 第三方小组件：内容完全交给子 View，选中态在 dispatchDraw 里盖在最上层。
        if (kind == KIND_WIDGET) return;
        // VPN 快捷磁贴：自绘电源环 + 客户端名 + 连接状态，完全没有背面
        if (kind == KIND_VPN) {
            drawVpn(c);
            drawChrome(c);
            return;
        }
        // 应用背面挂组件：背面只铺底色，RemoteViews 由子 View 绘制；选中态在 dispatchDraw 补。
        if (widgetOnBack && widgetView != null && showBack) return;

        boolean playerFront = kind == KIND_APP && nowPlaying && !showBack && !editingMode;
        // 13 磁贴差异化设计：只在正面、非翻面、非播放态时接管；背面/播放器仍走原逻辑
        if (design != DESIGN_NONE && !showBack && !playerFront) {
            drawDesigned(c);
            drawChrome(c);
            return;
        }
        // 时钟磁贴背面：日历 + 天气卡片（不走通用文字背板）
        if (kind == KIND_CLOCK && showBack && !editingMode && design == DESIGN_CLOCK) {
            drawDesignClockBack(c);
            drawChrome(c);
            return;
        }
        // 天气磁贴背面：地点、当前温度、今日/明日预报（不走通用 App 背板）
        if (design == DESIGN_WEATHER && showBack && !editingMode) {
            drawDesignWeatherBack(c);
            drawChrome(c);
            return;
        }
        // 视频磁贴：底色已铺好，画面交给上面的 TextureView
        if (kind == KIND_PIC && videoPath != null) {
            if (videoView == null) {
                // 没在播：画个播放按钮，让磁贴看起来是可以点的
                drawVideoIdle(c);
                drawChrome(c);
            }
            return;   // 正在播时覆盖层在 dispatchDraw 里画到视频之上
        }
        if (kind == KIND_APP || kind == KIND_PIC) {
            if (kind == KIND_APP && showBack && !backTitle.isEmpty()) {
                drawBackPanel(c);
            } else if (playerFront) {
                drawPlayerUI(c);
            } else if (kind == KIND_APP && animDrawable != null && fullBleed) {
                drawAnimCover(c);
            } else if (kind == KIND_PIC && transitioning && drawTransition(c)) {
                // 图片过渡动效接管绘制
            } else if (icon != null && !icon.isRecycled() && fullBleed) {
                if (kind == KIND_PIC) {
                    drawCover(c);
                } else if (iconStyle == ICON_HOLO && !customArt && sz != SZ_WIDE) {
                    drawHoloTile(c);
                } else if (iconStyle == ICON_CONTAIN) {
                    drawContain(c);
                } else if (sz == SZ_WIDE && !customArt) {
                    drawWideTile(c);
                } else {
                    drawCover(c);
                }
            } else {
                if (icon != null && !icon.isRecycled()) {
                    c.drawBitmap(icon, null, iconRect, iconPaint);
                }
                if (sz != SZ_SMALL) drawName(c);
            }
        } else if (kind == KIND_MORE) {
            drawPlus(c);
        } else if (kind == KIND_BATTERY && !showBack) {
            drawBattery(c);
        } else {
            drawStat(c);
        }
        drawChrome(c);
    }

    /** 编辑/选中/锁/角标等通用覆盖层（原 onDraw 末尾逻辑） */
    private void drawChrome(Canvas c) {
        if (candySkin && !candyShellDrawn && kind != KIND_WIDGET) {
            float cr = Math.min(candyRadius, Math.min(getWidth(), getHeight()) * 0.30f);
            float in = 0.9f * dens;
            candyEdgePaint.setStyle(Paint.Style.STROKE);
            candyEdgePaint.setStrokeWidth(1.25f * dens);
            candyEdgePaint.setColor(0xE6FFFFFF);
            c.drawRoundRect(in, in, getWidth() - in, getHeight() - in, cr, cr, candyEdgePaint);
        }
        if (dimmed) c.drawRect(0, 0, getWidth(), getHeight(), dimPaint);
        if (selected) {
            float in = 3f * dens;
            c.drawRect(in, in, getWidth() - in, getHeight() - in, borderPaint);
        }
        if (editingMode) drawLockBadge(c);
        if (badge > 0 && sz != SZ_SMALL && !(showBack && backUnread)) {
            String b = String.valueOf(badge);
            float bw = badgePaint.measureText(b);
            c.drawText(b, getWidth() - padL - bw, padT + badgePaint.getTextSize() * 0.9f, badgePaint);
        }
    }

    // ==== 设计磁贴绘制分派（Task 1 先实现 clock/settings/more，其余逐步补） ====
    private void drawDesigned(Canvas c) {
        if (moonSkin) { MoonArt.drawDesign(c, this); return; }
        if (ronovaSkin) { drawRonovaDesign(c); return; }
        switch (design) {
            case DESIGN_CLOCK: drawDesignClock(c); break;
            case DESIGN_SETTINGS: drawDesignSettings(c); break;
            case DESIGN_MORE: drawDesignMore(c); break;
            case DESIGN_CALC: drawDesignCalc(c); break;
            case DESIGN_NOTES: drawDesignNotes(c); break;
            case DESIGN_FILES: drawDesignFiles(c); break;
            case DESIGN_CONTACTS: drawDesignContacts(c); break;
            case DESIGN_RECORDER: drawDesignRecorder(c); break;
            case DESIGN_CALENDAR: drawDesignCalendar(c); break;
            case DESIGN_SMS: drawDesignSms(c); break;
            case DESIGN_WEATHER: drawDesignWeather(c); break;
            case DESIGN_GALLERY: drawDesignGallery(c); break;
            case DESIGN_CAMERA: drawDesignCamera(c); break;
            default: if (icon != null && !icon.isRecycled()) c.drawBitmap(icon, null, iconRect, iconPaint); break;
        }
        drawInfoLayer(c);
    }

    // ---------- CLOCK ----------
    private void drawDesignClock(Canvas c) {
        long now = System.currentTimeMillis();
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setFirstDayOfWeek(java.util.Calendar.MONDAY);
        cal.setMinimalDaysInFirstWeek(4);
        int hh = cal.get(java.util.Calendar.HOUR_OF_DAY), mm = cal.get(java.util.Calendar.MINUTE), ss = cal.get(java.util.Calendar.SECOND);
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        if (moonSkin) {
            MoonArt.drawClock(c, this, cal, hh, mm);
            return;
        }
        if (ronovaSkin) {
            drawRonovaClock(c, cal, hh, mm);
            return;
        }
        if (sz == SZ_SMALL) {
            // 模拟表盘 + 转动指针
            float r = Math.min(getWidth(), getHeight()) * 0.34f;
            designPaint.setStyle(Paint.Style.STROKE);
            designPaint.setStrokeWidth(2.5f * dens);
            designPaint.setColor(sk(Color.WHITE));
            c.drawCircle(cx, cy, r, designPaint);
            drawHand(c, cx, cy, r * 0.5f, (hh % 12 + mm / 60f) * 30f, 3f * dens);
            drawHand(c, cx, cy, r * 0.75f, mm * 6f, 2f * dens);
            drawHand(c, cx, cy, r * 0.85f, ss * 6f, 1f * dens);
        } else if (sz == SZ_MEDIUM) {
            digitPaint.setTextSize(Math.min(getWidth(), getHeight()) * 0.22f);
            String t = String.format(java.util.Locale.US, "%02d:%02d", hh, mm);
            float tw = digitPaint.measureText(t);
            c.drawText(t, cx - tw / 2, cy, digitPaint);
            digitPaint.setTextSize(11 * dens);
            digitPaint.setColor(sk(0xCCFFFFFF));
            String ds = (cal.get(java.util.Calendar.MONTH) + 1) + "月" + cal.get(java.util.Calendar.DAY_OF_MONTH) + "日";
            c.drawText(ds, cx - digitPaint.measureText(ds) / 2, cy + 16 * dens, digitPaint);
            digitPaint.setColor(sk(Color.WHITE));
        } else {
            // 4×2 大翻页数字：4 位 HHMM，翻转用 scaleY 模拟
            String t = String.format(java.util.Locale.US, "%02d%02d", hh, mm);
            float cw = getWidth() * 0.17f, chh = getHeight() * 0.5f;
            float total = cw * 4 + 3 * 4 * dens;
            float sx = cx - total / 2;
            for (int i = 0; i < 4; i++) {
                float flip = 1f;
                // 分钟个位变化时该位做一次翻页
                if (i == 3) flip = Math.abs(designPhase - 0.5f) * 2f * 0.35f + 0.65f;
                float x = sx + i * (cw + 4 * dens);
                designPaint.setStyle(Paint.Style.FILL);
                designPaint.setColor(sk(0xFF1E1E24));
                c.drawRoundRect(x, cy - chh / 2, x + cw, cy + chh / 2, 8 * dens, 8 * dens, designPaint);
                c.save();
                c.translate(x + cw / 2, cy);
                c.scale(1f, flip);
                digitPaint.setTextSize(chh * 0.7f);
                digitPaint.setTextAlign(Paint.Align.CENTER);
                c.drawText(String.valueOf(t.charAt(i)), 0, chh * 0.26f, digitPaint);
                c.restore();
            }
            digitPaint.setTextAlign(Paint.Align.LEFT);
        }
    }
    // ================= RONOVA v8 「黄金法阵」 =================
    private static final float[][] RN_GEAR_RAYS = {
            {17, 6.5f, 17, 9.5f}, {17, 24.5f, 17, 27.5f}, {6.5f, 17, 9.5f, 17},
            {24.5f, 17, 27.5f, 17}, {9.6f, 9.6f, 11.7f, 11.7f}, {22.3f, 22.3f, 24.4f, 24.4f},
            {24.4f, 9.6f, 22.3f, 11.7f}, {11.7f, 22.3f, 9.6f, 24.4f}
    };

    private float ronovaRadius(float w, float h) {
        float m = Math.min(w, h);
        return sz == SZ_SMALL ? m * 0.178f : m * 0.12f;
    }

    private float moonRadius(float w, float h) {
        float m = Math.min(w, h);
        return Math.min(m * 0.16f, 14f * dens);
    }

    /** 未显式传入元素时，按磁贴类型给一个默认元素色 */
    private int ronovaElement() {
        if (ronovaElem >= 0) return ronovaElem;
        if (design == DESIGN_WEATHER) return 1;
        if (design == DESIGN_CLOCK || design == DESIGN_CALENDAR
                || design == DESIGN_GALLERY || design == DESIGN_CAMERA) return 5;
        if (design == DESIGN_CONTACTS || design == DESIGN_SMS) return 6;
        if (design == DESIGN_RECORDER) return 3;
        if (design == DESIGN_SETTINGS || design == DESIGN_FILES
                || design == DESIGN_NOTES || design == DESIGN_CALC) return 2;
        if (kind == KIND_VPN) return 0;
        if (kind == KIND_BATTERY) return 2;
        return -1;
    }

    private int ronovaGlowRgb() {
        switch (ronovaElement()) {
            case 0: return 0x8FE3C9;   // 风 · 薄荷青
            case 1: return 0x7CD6EE;   // 水 · 雾青
            case 2: return 0xFFC37A;   // 岩 · 暖岩
            case 3: return 0xFF8E7A;   // 火 · 桃
            case 4: return 0xC9A2FF;   // 雷 · 藕紫
            case 5: return 0xA6EEF5;   // 冰 · 冰青
            case 6: return 0xB6DE6A;   // 草 · 嫩绿
            default: return 0xFF7E92;  // 绯 · 默认
        }
    }

    private int ronovaGlowAlpha() {
        switch (ronovaElement()) {
            case 0: return 68;
            case 1: return 62;
            case 2: return 74;
            case 3: return 80;
            case 4: return 70;
            case 5: return 60;
            case 6: return 58;
            default: return 88;
        }
    }

    private int ronovaGlowColor(int alpha) {
        return (Math.max(0, Math.min(255, alpha)) << 24) | ronovaGlowRgb();
    }

    private static int rnWithAlpha(int color, int alpha) {
        return (Math.max(0, Math.min(255, alpha)) << 24) | (color & 0x00FFFFFF);
    }

    /** v8 黄金法阵底：黑曜漆底 + 底部赤红底光 + 金线外框 + 内衬细金边 */
    private void drawRonovaGlass(Canvas c) {
        float W = getWidth(), H = getHeight();
        if (W <= 0 || H <= 0) return;
        rnPaint.setAlpha(255);
        rnStroke.setAlpha(255);
        float r = ronovaRadius(W, H);
        rnPath.reset();
        rnPath.addRoundRect(0, 0, W, H, r, r, Path.Direction.CW);
        int save = c.save();
        c.clipPath(rnPath);
        // 黑曜漆底（160deg）：#1A080A → #0D0405 → #080203
        if (W != rnGlassW || H != rnGlassH || sz != rnGlassSz) {
            rnGlassW = W;
            rnGlassH = H;
            rnGlassSz = sz;
            rnGlassBg = new LinearGradient(0, 0, W, H,
                    new int[]{0xFF1A080A, 0xFF0D0405, 0xFF080203},
                    new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
            float gr0 = Math.max(W, H) * 0.80f;
            rnGlassGlow = new RadialGradient(0, 0, gr0,
                    new int[]{0x948E1422, 0x9E36080D, 0x66100507, 0x00000000},
                    new float[]{0f, 0.38f, 0.62f, 0.78f}, Shader.TileMode.CLAMP);
            rnGlassHl = new LinearGradient(r * 0.6f, 0, W - r * 0.6f, 0,
                    new int[]{0x00FFF1C4, 0x3AFFF1C4, 0x00FFF1C4},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        }
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setShader(rnGlassBg);
        c.drawRect(0, 0, W, H, rnPaint);
        // 底部赤红底光 radial-gradient(120% 96% at 50% 118%)
        float gr = Math.max(W, H) * 0.80f;
        c.save();
        c.translate(W * 0.5f, H * 1.18f);
        c.scale(1f, 0.78f);
        rnPaint.setShader(rnGlassGlow);
        c.drawCircle(0, 0, gr, rnPaint);
        c.restore();
        // 顶部金线高光
        float hl = Math.max(1f, dens);
        rnPaint.setShader(rnGlassHl);
        c.drawRect(r * 0.4f, hl, W - r * 0.4f, hl + hl, rnPaint);
        // 内衬 2px 金线（small 4px）
        float inset = Math.max(2f, Math.min(W, H) * (sz == SZ_SMALL ? 0.036f : 0.022f));
        rnStroke.setStyle(Paint.Style.STROKE);
        rnStroke.setStrokeWidth(Math.max(1f, dens * 0.75f));
        rnStroke.setColor(0x29D9A441);
        rnStroke.setShader(null);
        rnRect.set(inset, inset, W - inset, H - inset);
        float ir = Math.max(0f, r - inset);
        c.drawRoundRect(rnRect, ir, ir, rnStroke);
        c.restoreToCount(save);
        // 外框 1px 金线 rgba(217,164,65,.58)
        rnStroke.setStyle(Paint.Style.STROKE);
        rnStroke.setStrokeWidth(Math.max(1f, dens * 0.9f));
        rnStroke.setColor(0x94D9A441);
        rnStroke.setShader(null);
        rnRect.set(0.5f, 0.5f, W - 0.5f, H - 0.5f);
        float rr2 = Math.max(0f, r - 0.5f);
        c.drawRoundRect(rnRect, rr2, rr2, rnStroke);
    }

    /** 玻璃内容分派（外层已按圆角裁切） */
    private void drawRonovaContent(Canvas c) {
        rnPaint.setAlpha(255);
        rnStroke.setAlpha(255);
        if (widgetOnBack && widgetView != null && showBack) return;
        if (kind == KIND_VPN) { drawVpn(c); return; }
        boolean playerFront = kind == KIND_APP && nowPlaying && !showBack && !editingMode;
        if (design != DESIGN_NONE && !showBack && !playerFront) { drawDesigned(c); return; }
        if (kind == KIND_CLOCK && showBack && !editingMode && design == DESIGN_CLOCK) { drawDesignClockBack(c); return; }
        if (design == DESIGN_WEATHER && showBack && !editingMode) { drawDesignWeatherBack(c); return; }
        if (kind == KIND_BATTERY && !showBack) { drawRonovaBattery(c); return; }
        if (kind == KIND_APP) {
            if (showBack && !backTitle.isEmpty()) { drawBackPanel(c); return; }
            if (playerFront) { drawPlayerUI(c); return; }
            drawRonovaApp(c);
            return;
        }
        if (kind == KIND_MORE) { drawDesigned(c); return; }
        if (sz != SZ_SMALL) drawName(c);
    }

    /** 绯雾玻璃设计磁贴分派 */
    private void drawRonovaDesign(Canvas c) {
        switch (design) {
            case DESIGN_CLOCK: drawDesignClock(c); break;   // 内部转 drawRonovaClock
            case DESIGN_WEATHER: drawRonovaWeather(c); break;
            case DESIGN_GALLERY: drawRonovaGallery(c); break;
            case DESIGN_CALENDAR: drawRonovaCalendar(c); break;
            case DESIGN_CONTACTS: drawRonovaContacts(c); break;
            case DESIGN_SETTINGS: drawRonovaGlyph(c, "设置", 1); break;
            case DESIGN_FILES: drawRonovaGlyph(c, "文件", 2); break;
            case DESIGN_SMS: drawRonovaGlyph(c, "短信", 3); break;
            case DESIGN_CAMERA: drawRonovaGlyph(c, "相机", 4); break;
            case DESIGN_NOTES: drawRonovaGlyph(c, "笔记", 5); break;
            case DESIGN_CALC: drawRonovaGlyph(c, "计算器", 6); break;
            case DESIGN_RECORDER: drawRonovaGlyph(c, "录音机", 7); break;
            case DESIGN_MORE: drawRonovaGlyph(c, "全部应用", 8); break;
            default: drawRonovaApp(c); break;
        }
    }

    /** 小标：元素宝石点 + 中文 + 西文小字（如「时刻 HOROLOGIUM」） */
    private void drawRnLabel(Canvas c, float x, float y, String cn, String en, float size) {
        float dr = Math.max(1.6f, size * 0.21f);
        float dcx = x + dr, dcy = y - size * 0.30f;
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setShader(null);
        rnPaint.setColor(ronovaGlowColor(70));
        c.drawCircle(dcx, dcy, dr * 2.1f, rnPaint);
        rnPaint.setColor(ronovaGlowColor(255));
        c.drawCircle(dcx, dcy, dr, rnPaint);
        float tx = x + dr * 2f + size * 0.38f;
        rnText.setTypeface(Typeface.DEFAULT);
        rnText.setTextAlign(Paint.Align.LEFT);
        rnText.setTextSize(size);
        rnText.setLetterSpacing(0.22f);
        rnText.setColor(RN_LABEL);
        rnText.setShader(null);
        rnText.clearShadowLayer();
        c.drawText(cn, tx, y, rnText);
        if (en != null && !en.isEmpty()) {
            float w = rnText.measureText(cn);
            rnText.setTextSize(size * 0.64f);
            rnText.setLetterSpacing(0.36f);
            rnText.setColor(RN_LABEL_EN);
            c.drawText(en, tx + w + size * 0.55f, y, rnText);
        }
        rnText.setLetterSpacing(0f);
    }

    /** 鎏白衬线渐变文字（保留给旧调用） */
    private void rnFoil(Canvas c, String s, float x, float baseY, float size, Paint.Align align,
                        int top, int mid, int bot, boolean shadow) {
        rnText.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        rnText.setTextAlign(align);
        rnText.setTextSize(size);
        rnText.setLetterSpacing(0f);
        rnText.clearShadowLayer();
        rnText.setShader(null);
        if (shadow) {
            rnText.setColor(0x66000000);
            c.drawText(s, x, baseY + Math.max(1.5f, size * 0.035f), rnText);
        }
        rnText.setShader(new LinearGradient(0, baseY - size * 0.82f, 0, baseY + size * 0.12f,
                new int[]{top, mid, bot}, new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
        rnText.setColor(0xFFFFFFFF);
        c.drawText(s, x, baseY, rnText);
        rnText.setShader(null);
        rnText.clearShadowLayer();
    }

    /** v8 金箔衬线字：#FFF5D4 → #F1CB7B → #C78A33 → #F8E1A5 */
    private void rnFoilGold(Canvas c, String s, float x, float baseY, float size, Paint.Align align,
                            boolean shadow) {
        rnText.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        rnText.setTextAlign(align);
        rnText.setTextSize(size);
        rnText.setLetterSpacing(0f);
        rnText.clearShadowLayer();
        rnText.setShader(null);
        if (shadow) {
            rnText.setColor(0x77000000);
            c.drawText(s, x, baseY + Math.max(1.5f, size * 0.035f), rnText);
        }
        rnText.setShader(new LinearGradient(0, baseY - size * 0.84f, 0, baseY + size * 0.12f,
                new int[]{0xFFFFF5D4, 0xFFF1CB7B, 0xFFC78A33, 0xFFF8E1A5},
                new float[]{0f, 0.36f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        rnText.setColor(0xFFFFFFFF);
        c.drawText(s, x, baseY, rnText);
        rnText.setShader(null);
        rnText.clearShadowLayer();
    }

    /** 八芒星环法阵：外环 + 星形 + 菱方 + 赤红虚线内环（rot 按 45° 对称可无缝续转） */
    private void rnSeal(Canvas c, float cx, float cy, float r, float rotRad, int alpha) {
        int save = c.save();
        c.translate(cx, cy);
        c.rotate((float) Math.toDegrees(rotRad));
        rnStroke.setStyle(Paint.Style.STROKE);
        rnStroke.setStrokeCap(Paint.Cap.ROUND);
        rnStroke.setStrokeJoin(Paint.Join.ROUND);
        rnStroke.setShader(null);
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setShader(null);
        // 外双环
        rnStroke.setColor(rnWithAlpha(RN_GOLD, alpha));
        rnStroke.setStrokeWidth(Math.max(1.1f, r * 0.020f));
        c.drawCircle(0, 0, r * 0.985f, rnStroke);
        rnStroke.setStrokeWidth(Math.max(0.8f, r * 0.010f));
        rnStroke.setColor(rnWithAlpha(RN_GOLD_HI, (int) (alpha * 0.62f)));
        c.drawCircle(0, 0, r * 0.90f, rnStroke);
        // 八芒星折线
        rnPath.reset();
        for (int i = 0; i < 16; i++) {
            double a = -Math.PI / 2.0 + i * Math.PI / 8.0;
            float rad = (i % 2 == 0) ? r * 0.95f : r * 0.54f;
            float px = (float) (Math.cos(a) * rad), py = (float) (Math.sin(a) * rad);
            if (i == 0) rnPath.moveTo(px, py); else rnPath.lineTo(px, py);
        }
        rnPath.close();
        rnStroke.setStrokeWidth(Math.max(0.9f, r * 0.013f));
        rnStroke.setColor(rnWithAlpha(RN_GOLD, (int) (alpha * 0.88f)));
        c.drawPath(rnPath, rnStroke);
        // 同心细环
        rnStroke.setStrokeWidth(Math.max(0.8f, r * 0.009f));
        rnStroke.setColor(rnWithAlpha(RN_GOLD, (int) (alpha * 0.58f)));
        c.drawCircle(0, 0, r * 0.76f, rnStroke);
        c.drawCircle(0, 0, r * 0.56f, rnStroke);
        // 两枚旋转方框（菱方）
        rnPath.reset();
        rnPath.moveTo(0, -r * 0.56f); rnPath.lineTo(r * 0.56f, 0);
        rnPath.lineTo(0, r * 0.56f); rnPath.lineTo(-r * 0.56f, 0); rnPath.close();
        rnStroke.setStrokeWidth(Math.max(1f, r * 0.015f));
        rnStroke.setColor(rnWithAlpha(RN_GOLD, (int) (alpha * 0.82f)));
        c.drawPath(rnPath, rnStroke);
        float s2 = r * 0.54f * 0.7071f;
        rnPath.reset();
        rnPath.moveTo(-s2, -s2); rnPath.lineTo(s2, -s2);
        rnPath.lineTo(s2, s2); rnPath.lineTo(-s2, s2); rnPath.close();
        rnStroke.setStrokeWidth(Math.max(0.8f, r * 0.011f));
        rnStroke.setColor(rnWithAlpha(RN_GOLD, (int) (alpha * 0.56f)));
        c.drawPath(rnPath, rnStroke);
        // 赤红虚线内环
        rnStroke.setColor(rnWithAlpha(RN_ROSE, Math.min(255, alpha + 10)));
        rnStroke.setStrokeWidth(Math.max(1f, r * 0.015f));
        rnRect.set(-r * 0.40f, -r * 0.40f, r * 0.40f, r * 0.40f);
        for (int i = 0; i < 20; i++) {
            c.drawArc(rnRect, i * 18f, 10.5f, false, rnStroke);
        }
        // 八向刻度与菱形节点
        rnStroke.setColor(rnWithAlpha(RN_GOLD, alpha));
        rnStroke.setStrokeWidth(Math.max(1f, r * 0.012f));
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4.0;
            float c1 = (float) Math.cos(a), s1 = (float) Math.sin(a);
            c.drawLine(c1 * r * 0.90f, s1 * r * 0.90f, c1 * r * 0.97f, s1 * r * 0.97f, rnStroke);
            float dx = c1 * r * 0.90f, dy = s1 * r * 0.90f, ds = r * 0.032f;
            rnPath.reset();
            rnPath.moveTo(dx, dy - ds); rnPath.lineTo(dx + ds, dy);
            rnPath.lineTo(dx, dy + ds); rnPath.lineTo(dx - ds, dy); rnPath.close();
            rnPaint.setColor(rnWithAlpha(RN_GOLD_HI, Math.min(255, alpha + 15)));
            c.drawPath(rnPath, rnPaint);
        }
        c.restoreToCount(save);
        rnPaint.setAlpha(255);
        rnStroke.setAlpha(255);
    }

    /** v8 瞳孔八芒星纹（纯图案、透明底、无圆底色块）：宽瓣金线 + 亮白星心 */
    /** 圆角多边形：把每个尖角用短二次贝塞尔倒圆（保留原轮廓方向），pts 为 [x0,y0,x1,y1...] */
    private void rnBuildRoundedPoly(float[] pts, float trim) {
        int n = pts.length / 2;
        rnPath.reset();
        for (int i = 0; i < n; i++) {
            int ip = (i + n - 1) % n;
            int inx = (i + 1) % n;
            float x = pts[i * 2], y = pts[i * 2 + 1];
            float dxp = pts[ip * 2] - x, dyp = pts[ip * 2 + 1] - y;
            float dxn = pts[inx * 2] - x, dyn = pts[inx * 2 + 1] - y;
            float lp = (float) Math.hypot(dxp, dyp);
            float ln = (float) Math.hypot(dxn, dyn);
            if (lp < 0.0001f || ln < 0.0001f) continue;
            float tp = Math.min(trim, lp * 0.45f);
            float tn = Math.min(trim, ln * 0.45f);
            float ax = x + dxp / lp * tp, ay = y + dyp / lp * tp;
            float bx = x + dxn / ln * tn, by = y + dyn / ln * tn;
            if (i == 0) rnPath.moveTo(ax, ay); else rnPath.lineTo(ax, ay);
            rnPath.quadTo(x, y, bx, by);
        }
        rnPath.close();
    }

    /** 若娜瓦瞳孔七芒星纹（对照原版 7 枚相接菱形瓣 + 中央七芒星，纯图案透明底）：亮黄原版色；litPetals=0..7，电量每降一档熄灭一枚菱形瓣 */
    private void rnPupilPattern(Canvas c, float cx, float cy, float radius, float phase, int litPetals) {
        float pulse = 0.5f + 0.5f * (float) Math.sin(phase * Math.PI * 2.0);
        int lit = Math.max(0, Math.min(7, litPetals));
        boolean anyLit = lit > 0;
        rnPaint.setAlpha(255);
        rnStroke.setAlpha(255);
        // 亮黄柔光呼吸（透明底，只铺暖黄光晕）
        int ga = anyLit ? (int) (48 + 34 * pulse) : 18;
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setShader(new RadialGradient(cx, cy, radius * 1.60f,
                new int[]{(ga << 24) | 0xFFD23A, ((ga / 2) << 24) | 0xFF9E1E, 0x00000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, radius * 1.60f, rnPaint);
        rnPaint.setShader(null);
        float k = radius / 82f;
        float petalStep = 360f / 7f;
        float halfStep = 180f / 7f;
        // 中央七芒星瞳心：与原版一致，星尖正对七枚菱形瓣之间的空隙、一直填到相邻瓣肩部相接处；
        // 先铺满中央星形，再把 7 枚菱形瓣叠画在上层，由花瓣轮廓收边，星芒填满空隙且不盖住菱形
        float[] starPts = new float[28];
        float stOuter = 48.0f * k;
        float stInner = 14.4f * k;
        for (int i = 0; i < 14; i++) {
            double ang = Math.toRadians(i * halfStep);
            float rr = (i % 2 == 0) ? stOuter : stInner;
            starPts[i * 2] = cx + (float) (Math.sin(ang) * rr);
            starPts[i * 2 + 1] = cy - (float) (Math.cos(ang) * rr);
        }
        rnBuildRoundedPoly(starPts, 2.8f * k);
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setAlpha(255);
        rnPaint.setShader(new RadialGradient(cx, cy, 54 * k,
                new int[]{0xFFFFFFFF, 0xFFFFFCE0, anyLit ? 0xFFFFE467 : 0xFFE2C36A},
                new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP));
        c.drawPath(rnPath, rnPaint);
        rnPaint.setShader(null);
        rnPaint.setColor(0xFFFFFFFF);
        c.drawCircle(cx, cy, Math.max(0.85f, radius * 0.060f), rnPaint);
        // 7 枚 kite 菱形花瓣：加宽肩部使相邻瓣在肩角相接，中央留出原版七芒星形；各尖角略倒圆增加圆润感
        float[] petalPts = {0, -15 * k, 21.4f * k, -43 * k, 0, -82 * k, -21.4f * k, -43 * k};
        rnBuildRoundedPoly(petalPts, 4.8f * k);
        rnStroke.setStyle(Paint.Style.STROKE);
        rnStroke.setStrokeCap(Paint.Cap.ROUND);
        rnStroke.setStrokeJoin(Paint.Join.ROUND);
        // 先画熄灭的瓣：暗褐金细轮廓 + 极淡余温
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setShader(null);
        rnPaint.setAlpha(255);
        rnPaint.setColor(0x0CFFB733);
        rnStroke.setShader(null);
        rnStroke.setAlpha(255);
        rnStroke.setColor(0xA69C7B40);
        rnStroke.setStrokeWidth(Math.max(1f, radius * 0.045f));
        for (int i = 0; i < 7; i++) {
            if (i < lit) continue;
            float ang = 180f + ((i + 4) % 7) * petalStep;
            c.save();
            c.rotate(ang, cx, cy);
            c.translate(cx, cy);
            c.drawPath(rnPath, rnPaint);
            c.drawPath(rnPath, rnStroke);
            c.restore();
        }
        // 再画点亮瓣：黑褐/黑描边 + 暖黄内填（与原版一致：点亮只亮内芯，轮廓保持黑色）
        for (int i = 0; i < 7; i++) {
            if (i >= lit) continue;
            float ang = 180f + ((i + 4) % 7) * petalStep;
            c.save();
            c.rotate(ang, cx, cy);
            c.translate(cx, cy);
            rnPaint.setAlpha(255);
            rnStroke.setAlpha(255);
            rnPaint.setStyle(Paint.Style.FILL);
            rnPaint.setShader(new RadialGradient(0, -42 * k, 60 * k,
                    new int[]{0xF2FFF27A, 0xB8FFD23A, 0x38FF9E1E},
                    new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
            c.drawPath(rnPath, rnPaint);
            rnPaint.setShader(null);
            rnStroke.setShader(null);
            // 与熄灭瓣轮廓同色调的暗古金描边（不压黑）
            rnStroke.setColor(0xFF6A5026);
            rnStroke.setStrokeWidth(Math.max(1f, radius * 0.045f));
            c.drawPath(rnPath, rnStroke);
            c.restore();
        }
        rnPaint.setAlpha(255);
        rnStroke.setAlpha(255);
        rnStroke.setShader(null);
        rnPaint.setShader(null);
    }

    /** 暗色云朵剪影：黑金边 + 内部红线（v8 天气） */
    private void rnCloudDark(Canvas c, float x, float y, float w, float h, float strokeGold) {
        float s = w / 100f;
        float hy = h / 52f;
        rnPath.reset();
        rnPath.moveTo(x + 18 * s, y + 42 * hy);
        rnPath.lineTo(x + 72 * s, y + 42 * hy);
        rnPath.cubicTo(x + 78 * s, y + 42 * hy, x + 82 * s, y + 37 * hy, x + 82 * s, y + 32 * hy);
        rnPath.cubicTo(x + 82 * s, y + 27 * hy, x + 79 * s, y + 23 * hy, x + 73.8f * s, y + 22.2f * hy);
        rnPath.cubicTo(x + 70 * s, y + 14 * hy, x + 59 * s, y + 9 * hy, x + 47 * s, y + 15 * hy);
        rnPath.cubicTo(x + 37 * s, y + 7 * hy, x + 22 * s, y + 14 * hy, x + 20 * s, y + 26 * hy);
        rnPath.cubicTo(x + 13 * s, y + 27 * hy, x + 10 * s, y + 34 * hy, x + 18 * s, y + 42 * hy);
        rnPath.close();
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setShader(new LinearGradient(x, y, x, y + h,
                new int[]{0xF2180709, 0xF60B0304}, null, Shader.TileMode.CLAMP));
        c.drawPath(rnPath, rnPaint);
        rnPaint.setShader(null);
        rnStroke.setStyle(Paint.Style.STROKE);
        rnStroke.setStrokeWidth(strokeGold);
        rnStroke.setStrokeCap(Paint.Cap.ROUND);
        rnStroke.setStrokeJoin(Paint.Join.ROUND);
        rnStroke.setColor(0xCDD9A441);
        rnStroke.setShader(null);
        c.drawPath(rnPath, rnStroke);
        rnStroke.setStrokeWidth(Math.max(0.8f, strokeGold * 0.7f));
        rnStroke.setColor(0x88C4182A);
        c.drawLine(x + 36 * s, y + 33 * hy, x + 63 * s, y + 33 * hy, rnStroke);
        rnStroke.setColor(0x66D9A441);
        c.drawLine(x + 38 * s, y + 39 * hy, x + 60 * s, y + 39 * hy, rnStroke);
    }

    /** v8 黑金圆盘底 + 双金环 + 顶部元素宝石 + 金环涟漪（应用/系统小磁贴） */
    private void rnDrawDisc(Canvas c, float cx, float cy, float radius, float phase) {
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setShader(new RadialGradient(cx - radius * 0.22f, cy - radius * 0.30f, radius * 1.35f,
                new int[]{0xFF321016, 0xFF120508, 0xFF060203},
                new float[]{0f, 0.56f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, radius, rnPaint);
        // 底部赤红内晕
        rnPaint.setShader(new RadialGradient(cx, cy + radius * 0.6f, radius * 1.1f,
                new int[]{0x665E0D16, 0x005E0D16}, new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, radius, rnPaint);
        rnPaint.setShader(null);
        // 金环涟漪
        float wave = phase;
        rnStroke.setStyle(Paint.Style.STROKE);
        rnStroke.setShader(null);
        rnStroke.setStrokeCap(Paint.Cap.ROUND);
        rnStroke.setStrokeWidth(Math.max(1f, radius * 0.045f));
        rnStroke.setColor(rnWithAlpha(RN_GOLD, (int) (62 * (1f - wave))));
        c.drawCircle(cx, cy, radius * (1.02f + 0.20f * wave), rnStroke);
        // 外金环 + 内细金环
        rnStroke.setStrokeWidth(Math.max(1.2f, radius * 0.055f));
        rnStroke.setColor(0xE6D9A441);
        c.drawCircle(cx, cy, radius, rnStroke);
        rnStroke.setStrokeWidth(Math.max(0.8f, radius * 0.026f));
        rnStroke.setColor(0x52D9A441);
        c.drawCircle(cx, cy, radius * 0.84f, rnStroke);
        // 左上高光弧
        rnRect.set(cx - radius, cy - radius, cx + radius, cy + radius);
        rnStroke.setColor(0x8CFFF1C4);
        rnStroke.setStrokeWidth(Math.max(1f, radius * 0.045f));
        c.drawArc(rnRect, 198f, 56f, false, rnStroke);
        // 顶部元素宝石
        float twinkle = 0.55f + 0.45f * (float) Math.sin(phase * Math.PI * 2.0 + 0.7);
        float gy = cy - radius * 1.0f;
        float gr = radius * 0.105f;
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setShader(null);
        rnPaint.setColor(ronovaGlowColor((int) (56 + 34 * twinkle)));
        c.drawCircle(cx, gy, gr * 2.0f, rnPaint);
        rnPaint.setColor(0xFF090304);
        c.drawCircle(cx, gy, gr * 1.32f, rnPaint);
        rnPaint.setColor(ronovaGlowColor((int) (190 + 65 * twinkle)));
        c.drawCircle(cx, gy, gr, rnPaint);
        rnPaint.setColor(0xCCFFF8E6);
        c.drawCircle(cx - gr * 0.28f, gy - gr * 0.28f, gr * 0.32f, rnPaint);
        rnPaint.setAlpha(255);
        rnStroke.setAlpha(255);
    }

    /** 四角星芒 */
    private void rnSparkle(Canvas c, float cx, float cy, float r, int color) {
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setShader(null);
        rnPaint.setColor(rnWithAlpha(color, 36));
        c.drawCircle(cx, cy, r * 1.7f, rnPaint);
        rnPaint.setColor(color);
        rnPath2.reset();
        rnPath2.moveTo(cx, cy - r);
        rnPath2.quadTo(cx + r * 0.16f, cy - r * 0.16f, cx + r, cy);
        rnPath2.quadTo(cx + r * 0.16f, cy + r * 0.16f, cx, cy + r);
        rnPath2.quadTo(cx - r * 0.16f, cy + r * 0.16f, cx - r, cy);
        rnPath2.quadTo(cx - r * 0.16f, cy - r * 0.16f, cx, cy - r);
        rnPath2.close();
        c.drawPath(rnPath2, rnPaint);
        rnPaint.setAlpha(255);
    }

    /** 渐变绯月：外圆减去偏移圆，径向渐变 + 柔光 */
    private void rnCrescent(Canvas c, float cx, float cy, float d, float pulse) {
        float R = d * 0.5f;
        int haloA = Math.round(60 + 22 * pulse);
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setShader(new RadialGradient(cx, cy, R * 1.60f,
                new int[]{(haloA << 24) | 0x00FF6078, (haloA / 3 << 24) | 0x00FF6078, 0x00FF6078},
                new float[]{0.42f, 0.76f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, R * 1.60f, rnPaint);
        rnPath2.reset();
        rnPath2.addCircle(cx, cy, R, Path.Direction.CW);
        rnPath.reset();
        rnPath.addCircle(cx + d * 0.20f, cy - d * 0.18f, d * 0.555f, Path.Direction.CW);
        rnPath2.op(rnPath, Path.Op.DIFFERENCE);
        rnPaint.setShader(new RadialGradient(cx - d * 0.20f, cy + d * 0.16f, d * 0.86f,
                new int[]{0xFFFFE6D8, 0xFFFFA49C, 0xFFE43A58, 0xFF8C0E2A},
                new float[]{0f, 0.26f, 0.58f, 1f}, Shader.TileMode.CLAMP));
        c.drawPath(rnPath2, rnPaint);
        rnPaint.setShader(null);
    }

    /** 细线云朵图标（44×28 设计稿路径） */
    private void rnCloud(Canvas c, float x, float y, float w, float h, int color, float sw) {
        float sx = w / 44f, sy = h / 28f;
        rnPath.reset();
        rnPath.moveTo(x + 12 * sx, y + 22 * sy);
        rnPath.lineTo(x + 32 * sx, y + 22 * sy);
        rnPath.cubicTo(x + 36.4f * sx, y + 22 * sy, x + 39.1f * sx, y + 19.0f * sy, x + 38.7f * sx, y + 15.4f * sy);
        rnPath.cubicTo(x + 38.3f * sx, y + 11.9f * sy, x + 35.5f * sx, y + 9.7f * sy, x + 32.0f * sx, y + 10.1f * sy);
        rnPath.cubicTo(x + 30.6f * sx, y + 4.4f * sy, x + 25.6f * sx, y + 1.2f * sy, x + 20.4f * sx, y + 2.3f * sy);
        rnPath.cubicTo(x + 17.1f * sx, y + 3.0f * sy, x + 14.9f * sx, y + 5.4f * sy, x + 14.2f * sx, y + 8.8f * sy);
        rnPath.cubicTo(x + 11.0f * sx, y + 8.5f * sy, x + 8.3f * sx, y + 10.8f * sy, x + 7.8f * sx, y + 13.8f * sy);
        rnPath.cubicTo(x + 7.4f * sx, y + 16.8f * sy, x + 9.1f * sx, y + 19.8f * sy, x + 12.0f * sx, y + 22 * sy);
        rnPath.close();
        rnStroke.setStyle(Paint.Style.STROKE);
        rnStroke.setStrokeWidth(sw);
        rnStroke.setStrokeCap(Paint.Cap.ROUND);
        rnStroke.setStrokeJoin(Paint.Join.ROUND);
        rnStroke.setColor(color);
        rnStroke.setShader(null);
        c.drawPath(rnPath, rnStroke);
        rnPath.reset();
        rnPath.moveTo(x + 17 * sx, y + 25.5f * sy);
        rnPath.lineTo(x + 27 * sx, y + 25.5f * sy);
        rnStroke.setColor(rnWithAlpha(color, 0x80));
        c.drawPath(rnPath, rnStroke);
    }

    /** 圆角黑金面板（中等/宽应用磁贴）：黑曜底 + 底部赤光 + 金线描边 */
    private void drawRnBlock(Canvas c, float left, float top, float w, float h, float radius) {
        rnRect.set(left, top, left + w, top + h);
        rnPath.reset();
        rnPath.addRoundRect(rnRect, radius, radius, Path.Direction.CW);
        int save = c.save();
        c.clipPath(rnPath);
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setShader(new LinearGradient(left, top, left + w, top + h,
                new int[]{0xFF1A080A, 0xFF0D0405, 0xFF080203},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(left, top, left + w, top + h, rnPaint);
        c.save();
        c.translate(left + w * 0.5f, top + h * 1.14f);
        c.scale(1f, 0.78f);
        float gr = Math.max(w, h) * 0.82f;
        rnPaint.setShader(new RadialGradient(0, 0, gr,
                new int[]{0x8C8E1422, 0x8836080D, 0x55100507, 0x00000000},
                new float[]{0f, 0.40f, 0.66f, 0.82f}, Shader.TileMode.CLAMP));
        c.drawCircle(0, 0, gr, rnPaint);
        c.restore();
        float hl = Math.max(1f, dens);
        rnPaint.setShader(new LinearGradient(left + radius, 0, left + w - radius, 0,
                new int[]{0x00FFF1C4, 0x3AFFF1C4, 0x00FFF1C4},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(left + radius * 0.6f, top + hl, left + w - radius * 0.6f, top + hl + hl, rnPaint);
        c.restoreToCount(save);
        rnStroke.setStyle(Paint.Style.STROKE);
        rnStroke.setShader(null);
        rnStroke.setColor(0x94D9A441);
        rnStroke.setStrokeWidth(Math.max(1f, dens * 0.9f));
        rnRect.set(left + 0.5f, top + 0.5f, left + w - 0.5f, top + h - 0.5f);
        float rr = Math.max(0f, radius - 0.5f);
        c.drawRoundRect(rnRect, rr, rr, rnStroke);
        float inset = Math.max(2f, Math.min(w, h) * 0.03f);
        rnStroke.setColor(0x29D9A441);
        rnStroke.setStrokeWidth(Math.max(1f, dens * 0.75f));
        rnRect.set(left + inset, top + inset, left + w - inset, top + h - inset);
        float ir = Math.max(0f, radius - inset);
        c.drawRoundRect(rnRect, ir, ir, rnStroke);
    }

    /** 珍珠白线条图标（34×34 设计稿坐标系） */
    private void drawRnGlyph(Canvas c, int type, float cx, float cy, float size, int color, float sw) {
        float s = size / 34f;
        float ox = cx - 17f * s, oy = cy - 17f * s;
        rnStroke.setStyle(Paint.Style.STROKE);
        rnStroke.setStrokeWidth(sw);
        rnStroke.setStrokeCap(Paint.Cap.ROUND);
        rnStroke.setStrokeJoin(Paint.Join.ROUND);
        rnStroke.setColor(color);
        rnStroke.setShader(null);
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setColor(color);
        rnPaint.setShader(null);
        switch (type) {
            case 1: { // 设置：中心圆 + 八向短线
                c.drawCircle(ox + 17 * s, oy + 17 * s, 4.2f * s, rnStroke);
                for (float[] r : RN_GEAR_RAYS) {
                    c.drawLine(ox + r[0] * s, oy + r[1] * s, ox + r[2] * s, oy + r[3] * s, rnStroke);
                }
                break;
            }
            case 2: { // 文件：文件夹
                rnPath.reset();
                rnPath.moveTo(ox + 5 * s, oy + 10 * s);
                rnPath.quadTo(ox + 5 * s, oy + 8 * s, ox + 7 * s, oy + 8 * s);
                rnPath.lineTo(ox + 13 * s, oy + 8 * s);
                rnPath.lineTo(ox + 15.4f * s, oy + 11 * s);
                rnPath.lineTo(ox + 27 * s, oy + 11 * s);
                rnPath.quadTo(ox + 29 * s, oy + 11 * s, ox + 29 * s, oy + 13 * s);
                rnPath.lineTo(ox + 29 * s, oy + 24 * s);
                rnPath.quadTo(ox + 29 * s, oy + 26 * s, ox + 27 * s, oy + 26 * s);
                rnPath.lineTo(ox + 7 * s, oy + 26 * s);
                rnPath.quadTo(ox + 5 * s, oy + 26 * s, ox + 5 * s, oy + 24 * s);
                rnPath.close();
                c.drawPath(rnPath, rnStroke);
                break;
            }
            case 3: { // 短信：对话气泡 + 两行
                rnPath.reset();
                rnPath.moveTo(ox + 7 * s, oy + 9 * s);
                rnPath.lineTo(ox + 27 * s, oy + 9 * s);
                rnPath.quadTo(ox + 29 * s, oy + 9 * s, ox + 29 * s, oy + 11 * s);
                rnPath.lineTo(ox + 29 * s, oy + 22 * s);
                rnPath.quadTo(ox + 29 * s, oy + 24 * s, ox + 27 * s, oy + 24 * s);
                rnPath.lineTo(ox + 14 * s, oy + 24 * s);
                rnPath.lineTo(ox + 8 * s, oy + 29 * s);
                rnPath.lineTo(ox + 8 * s, oy + 24 * s);
                rnPath.lineTo(ox + 7 * s, oy + 24 * s);
                rnPath.quadTo(ox + 5 * s, oy + 24 * s, ox + 5 * s, oy + 22 * s);
                rnPath.lineTo(ox + 5 * s, oy + 11 * s);
                rnPath.quadTo(ox + 5 * s, oy + 9 * s, ox + 7 * s, oy + 9 * s);
                rnPath.close();
                c.drawPath(rnPath, rnStroke);
                c.drawLine(ox + 11 * s, oy + 15 * s, ox + 23 * s, oy + 15 * s, rnStroke);
                c.drawLine(ox + 11 * s, oy + 19 * s, ox + 19 * s, oy + 19 * s, rnStroke);
                break;
            }
            case 4: { // 相机
                rnRect.set(ox + 5 * s, oy + 10 * s, ox + 29 * s, oy + 27 * s);
                c.drawRoundRect(rnRect, 3 * s, 3 * s, rnStroke);
                c.drawCircle(ox + 17 * s, oy + 18.5f * s, 5.2f * s, rnStroke);
                rnPath.reset();
                rnPath.moveTo(ox + 12 * s, oy + 10 * s);
                rnPath.lineTo(ox + 14 * s, oy + 7 * s);
                rnPath.lineTo(ox + 20 * s, oy + 7 * s);
                rnPath.lineTo(ox + 22 * s, oy + 10 * s);
                c.drawPath(rnPath, rnStroke);
                break;
            }
            case 5: { // 笔记
                rnRect.set(ox + 7 * s, oy + 6 * s, ox + 27 * s, oy + 28 * s);
                c.drawRoundRect(rnRect, 3 * s, 3 * s, rnStroke);
                c.drawLine(ox + 11 * s, oy + 13 * s, ox + 23 * s, oy + 13 * s, rnStroke);
                c.drawLine(ox + 11 * s, oy + 18 * s, ox + 23 * s, oy + 18 * s, rnStroke);
                c.drawLine(ox + 11 * s, oy + 23 * s, ox + 18 * s, oy + 23 * s, rnStroke);
                break;
            }
            case 6: { // 计算器
                rnRect.set(ox + 7 * s, oy + 5 * s, ox + 27 * s, oy + 29 * s);
                c.drawRoundRect(rnRect, 3 * s, 3 * s, rnStroke);
                c.drawLine(ox + 11 * s, oy + 11 * s, ox + 23 * s, oy + 11 * s, rnStroke);
                float[] dx = {12.5f, 17f, 21.5f};
                for (float xx : dx) c.drawCircle(ox + xx * s, oy + 17 * s, sw * 0.62f, rnPaint);
                for (float xx : dx) c.drawCircle(ox + xx * s, oy + 22.5f, sw * 0.62f, rnPaint);
                break;
            }
            case 7: { // 录音机：麦克风
                rnRect.set(ox + 13 * s, oy + 6 * s, ox + 21 * s, oy + 20 * s);
                c.drawRoundRect(rnRect, 4 * s, 4 * s, rnStroke);
                rnPath.reset();
                rnPath.moveTo(ox + 9.5f * s, oy + 16.5f * s);
                rnPath.lineTo(ox + 9.5f * s, oy + 17.5f * s);
                rnRect.set(ox + 9.5f * s, oy + 10f * s, ox + 24.5f * s, oy + 25f * s);
                rnPath.arcTo(rnRect, 180f, -180f, false);
                rnPath.lineTo(ox + 24.5f * s, oy + 16.5f * s);
                c.drawPath(rnPath, rnStroke);
                c.drawLine(ox + 17 * s, oy + 25 * s, ox + 17 * s, oy + 29 * s, rnStroke);
                c.drawLine(ox + 12.5f * s, oy + 29 * s, ox + 21.5f * s, oy + 29 * s, rnStroke);
                break;
            }
            case 8: { // 全部应用：四宫格
                float gap = 2.6f * s;
                float q = (24 * s - gap) / 2f;
                float x0 = ox + 5 * s, y0 = oy + 5 * s;
                rnRect.set(x0, y0, x0 + q, y0 + q);
                c.drawRoundRect(rnRect, 2.5f * s, 2.5f * s, rnStroke);
                rnRect.set(x0 + q + gap, y0, x0 + 2 * q + gap, y0 + q);
                c.drawRoundRect(rnRect, 2.5f * s, 2.5f * s, rnStroke);
                rnRect.set(x0, y0 + q + gap, x0 + q, y0 + 2 * q + gap);
                c.drawRoundRect(rnRect, 2.5f * s, 2.5f * s, rnStroke);
                rnRect.set(x0 + q + gap, y0 + q + gap, x0 + 2 * q + gap, y0 + 2 * q + gap);
                c.drawRoundRect(rnRect, 2.5f * s, 2.5f * s, rnStroke);
                break;
            }
            case 9: { // 图库 / 相册
                rnRect.set(ox + 5 * s, oy + 7 * s, ox + 29 * s, oy + 27 * s);
                c.drawRoundRect(rnRect, 3 * s, 3 * s, rnStroke);
                c.drawCircle(ox + 12 * s, oy + 14 * s, 2 * s, rnStroke);
                rnPath.reset();
                rnPath.moveTo(ox + 7 * s, oy + 24 * s);
                rnPath.lineTo(ox + 14 * s, oy + 18 * s);
                rnPath.lineTo(ox + 19 * s, oy + 22 * s);
                rnPath.lineTo(ox + 23 * s, oy + 19 * s);
                rnPath.lineTo(ox + 29 * s, oy + 24 * s);
                c.drawPath(rnPath, rnStroke);
                break;
            }
            case 10: { // 联系人
                c.drawCircle(ox + 17 * s, oy + 12.4f * s, 5.2f * s, rnStroke);
                rnPath.reset();
                rnPath.moveTo(ox + 7.6f * s, oy + 27.8f * s);
                rnPath.cubicTo(ox + 8.6f * s, oy + 22.6f * s, ox + 12.2f * s, oy + 19.8f * s, ox + 17 * s, oy + 19.8f * s);
                rnPath.cubicTo(ox + 21.8f * s, oy + 19.8f * s, ox + 25.4f * s, oy + 22.6f * s, ox + 26.4f * s, oy + 27.8f * s);
                c.drawPath(rnPath, rnStroke);
                break;
            }
            default: {
                rnRect.set(ox + 8 * s, oy + 8 * s, ox + 26 * s, oy + 26 * s);
                c.drawRoundRect(rnRect, 4 * s, 4 * s, rnStroke);
                break;
            }
        }
    }

    /** 1×1 / 2×2 / 4×2 应用磁贴：v8 黑金圆盘（小尺寸）或黑金面板 + 官方图标（缺图标退回金线稿）+ 金米色名称 */
    private void drawRonovaApp(Canvas c) {
        float W = getWidth(), H = getHeight();
        float side, gap, labelSize;
        if (sz == SZ_SMALL) {
            side = Math.min(W, H) * 0.555f;
            gap = W * 0.065f;
            labelSize = Math.max(8.5f, Math.min(W * 0.094f, H * 0.095f));
        } else if (sz == SZ_MEDIUM) {
            side = Math.min(W, H) * 0.46f;
            gap = W * 0.045f;
            labelSize = W * 0.075f;
        } else {
            side = H * 0.55f;
            gap = H * 0.045f;
            labelSize = Math.max(10f * dens, H * 0.062f);
        }
        float total = side + gap + labelSize * 1.15f;
        float top = (H - total) / 2f;
        float left = (W - side) / 2f;
        if (sz == SZ_SMALL) {
            float cx = W / 2f, cy = top + side / 2f, radius = side / 2f;
            rnDrawDisc(c, cx, cy, radius, designPhase);
            if (icon != null && !icon.isRecycled()) {
                float is = radius * 1.05f;
                float il = cx - is / 2f, it = cy - is / 2f;
                float ir = is * 0.25f;
                rnRect.set(il, it, il + is, it + is);
                rnPath.reset();
                rnPath.addRoundRect(rnRect, ir, ir, Path.Direction.CW);
                int save = c.save();
                c.clipPath(rnPath);
                iconPaint.setAlpha(255);
                c.drawBitmap(icon, null, rnRect, iconPaint);
                c.restoreToCount(save);
            } else {
                drawRnGlyph(c, 8, cx, cy, side * 0.44f, 0xFFEDC47C,
                        Math.max(1.2f, side * 0.022f));
            }
        } else {
            drawRnBlock(c, left, top, side, side, side * 0.20f);
            if (icon != null && !icon.isRecycled()) {
                float is = side * 0.68f;
                float il = left + (side - is) / 2f, it = top + (side - is) / 2f;
                float ir = is * 0.24f;
                rnRect.set(il, it, il + is, it + is);
                rnPath.reset();
                rnPath.addRoundRect(rnRect, ir, ir, Path.Direction.CW);
                int save = c.save();
                c.clipPath(rnPath);
                iconPaint.setAlpha(255);
                c.drawBitmap(icon, null, rnRect, iconPaint);
                c.restoreToCount(save);
            } else {
                drawRnGlyph(c, 8, left + side / 2f, top + side / 2f, side * 0.44f,
                        0xFFEDC47C, Math.max(1.3f, side * 0.024f));
            }
        }
        String nm = label == null ? "" : label.trim();
        if (!nm.isEmpty()) {
            rnText.setTypeface(Typeface.DEFAULT);
            rnText.setTextAlign(Paint.Align.CENTER);
            rnText.setTextSize(labelSize);
            rnText.setLetterSpacing(0.16f);
            rnText.setColor(0xFFD9B27A);
            rnText.setShader(null);
            rnText.clearShadowLayer();
            String shown = TextUtils.ellipsize(nm, rnText, W * 0.92f, TextUtils.TruncateAt.END).toString();
            c.drawText(shown, W / 2f, top + side + gap + labelSize * 0.85f, rnText);
            rnText.setLetterSpacing(0f);
        }
    }

    /** 设置/文件/短信/相机/笔记/计算器/录音机/全部应用：小尺寸黑金圆盘，其余黑金面板 + 金线稿 + 名称 */
    private void drawRonovaGlyph(Canvas c, String name, int type) {
        float W = getWidth(), H = getHeight();
        float side, gap, labelSize;
        if (sz == SZ_SMALL) {
            side = Math.min(W, H) * 0.555f;
            gap = W * 0.065f;
            labelSize = Math.max(8.5f, Math.min(W * 0.094f, H * 0.095f));
        } else if (sz == SZ_MEDIUM) {
            side = Math.min(W, H) * 0.46f;
            gap = W * 0.045f;
            labelSize = Math.max(10f, W * 0.075f);
        } else {
            side = H * 0.55f;
            gap = H * 0.045f;
            labelSize = Math.max(10f * dens, H * 0.062f);
        }
        float total = side + gap + labelSize * 1.15f;
        float top = (H - total) / 2f;
        float left = (W - side) / 2f;
        int gly = 0xFFEDC47C;
        if (sz == SZ_SMALL) {
            float cx = W / 2f, cy = top + side / 2f;
            rnDrawDisc(c, cx, cy, side / 2f, designPhase);
            drawRnGlyph(c, type, cx, cy, side * 0.44f, gly, Math.max(1.2f, side * 0.022f));
        } else {
            drawRnBlock(c, left, top, side, side, side * 0.20f);
            // 面板内衬金线菱纹
            rnSeal(c, left + side / 2f, top + side / 2f, side * 0.42f, 0f, 26);
            drawRnGlyph(c, type, left + side / 2f, top + side / 2f, side * 0.42f,
                    gly, Math.max(1.3f, side * 0.024f));
        }
        if (name != null && !name.isEmpty()) {
            rnText.setTypeface(Typeface.DEFAULT);
            rnText.setTextAlign(Paint.Align.CENTER);
            rnText.setTextSize(labelSize);
            rnText.setLetterSpacing(0.16f);
            rnText.setColor(0xFFD9B27A);
            rnText.setShader(null);
            rnText.clearShadowLayer();
            String shown = TextUtils.ellipsize(name, rnText, W * 0.92f, TextUtils.TruncateAt.END).toString();
            c.drawText(shown, W / 2f, top + side + gap + labelSize * 0.85f, rnText);
            rnText.setLetterSpacing(0f);
        }
    }

    private void drawRonovaBattery(Canvas c) {
        float W = getWidth(), H = getHeight();
        String raw = big == null ? "" : big.replace("%", "").trim();
        float pct = 0f;
        try { pct = Float.parseFloat(raw); } catch (Exception ignored) { Logs.once("TileView.java:3736", ignored); }
        pct = Math.max(0f, Math.min(100f, pct));
        boolean charging = small != null && small.contains("充");
        // 每少 10% 熄灭一枚菱形瓣（原版七瓣）：100%/90% 七瓣全亮，80% 六瓣，…，30% 一瓣，20% 及以下全灭
        int litPetals = Math.max(0, Math.min(7, (int) Math.ceil(pct / 10f) - 2));

        if (sz == SZ_SMALL) {
            drawRnLabel(c, W * 0.11f, H * 0.185f, "电量", null, Math.max(7f, W * 0.075f));
            // 瞳孔八芒星纹居中放大，占据磁贴主要空间（不再配数字电量）
            rnPupilPattern(c, W * 0.5f, H * 0.525f, W * 0.315f, designPhase, litPetals);
            drawRnBars(c, W, H, pct, charging, true);
            return;
        }
        float pad = W * 0.075f;
        drawRnLabel(c, pad, H * 0.115f, "电量", charging ? "CHARGING" : "BATTERY",
                Math.max(8f, Math.min(W * 0.04f, H * 0.045f)));
        float pr = sz == SZ_WIDE ? H * 0.36f : Math.min(W, H) * 0.355f;
        rnPupilPattern(c, W * 0.5f, H * 0.50f, pr, designPhase, litPetals);
        drawRnBars(c, W, H, pct, charging, false);
        String st = charging ? "充电中"
                : (small == null || small.isEmpty() || "电池".equals(small) ? "" : small);
        if (!st.isEmpty()) {
            rnText.setTypeface(Typeface.DEFAULT);
            rnText.setTextSize(Math.max(7.5f, Math.min(W * 0.036f, H * 0.05f)));
            rnText.setLetterSpacing(0.18f);
            rnText.setColor(charging ? 0xFFFFB86A : RN_DIM2);
            rnText.setTextAlign(Paint.Align.RIGHT);
            c.drawText(st, W - pad, H * 0.115f, rnText);
            rnText.setTextAlign(Paint.Align.LEFT);
            rnText.setLetterSpacing(0f);
        }
    }

    private void drawRnBars(Canvas c, float W, float H, float pct, boolean charging, boolean small) {
        float x0 = small ? W * 0.105f : W * 0.075f;
        float x1 = small ? W * 0.895f : W * 0.925f;
        float bh = small ? Math.max(2.6f, H * 0.024f) : Math.max(4.5f * dens, H * 0.028f);
        float by = small ? H * 0.885f : H * 0.882f;
        float rad = bh * 0.55f;
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setShader(null);
        rnPaint.setColor(0x30D9A441);
        rnRect.set(x0, by, x1, by + bh);
        c.drawRoundRect(rnRect, rad, rad, rnPaint);
        float fillW = (x1 - x0) * pct / 100f;
        if (fillW > 0.5f) {
            fillW = Math.max(bh, fillW);
            rnRect.set(x0, by, x0 + fillW, by + bh);
            int c1 = 0xFFFFE4A4;
            int c2 = 0xFFD9A441;
            int c3 = charging ? 0xFFFF7A4A : 0xFFB01223;
            rnPaint.setShader(new LinearGradient(x0, 0, x0 + fillW, 0,
                    new int[]{c1, c2, c3}, new float[]{0f, 0.46f, 1f}, Shader.TileMode.CLAMP));
            c.drawRoundRect(rnRect, rad, rad, rnPaint);
            rnPaint.setShader(null);
            // 流光
            if (fillW > bh * 2.2f) {
                float sx = x0 + ((designPhase * 1.15f) % 1f) * fillW;
                float sw = Math.max(bh * 0.9f, fillW * 0.06f);
                rnRect.set(sx, by, Math.min(x0 + fillW, sx + sw), by + bh);
                rnPaint.setColor(0x66FFF8DE);
                c.drawRoundRect(rnRect, rad, rad, rnPaint);
            }
        }
    }

    /** v8 日轮天象：光晕 + 缓转八芒刻度环 + 赤红虚线环 + 发光日轮（hr 为八芒刻度环半径） */
    private void rnDrawSunWheel(Canvas c, float sunCx, float sunCy, float hr, float phase) {
        float pulse = 0.5f + 0.5f * (float) Math.sin(phase * Math.PI * 2.0);
        rnPaint.setAlpha(255);
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setShader(new RadialGradient(sunCx, sunCy, hr * 1.42f,
                new int[]{0x59FFC15A, 0x33E0643A, 0x18C4182A, 0x00000000},
                new float[]{0f, 0.36f, 0.64f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(sunCx, sunCy, hr * 1.42f, rnPaint);
        rnPaint.setShader(null);
        float spin = phase * (float) (Math.PI / 4.0) + 0.25f;
        int ss = c.save();
        c.translate(sunCx, sunCy);
        c.rotate((float) Math.toDegrees(spin));
        rnStroke.setStyle(Paint.Style.STROKE);
        rnStroke.setShader(null);
        rnStroke.setAlpha(255);
        rnStroke.setStrokeCap(Paint.Cap.ROUND);
        rnRect.set(-hr * 0.98f, -hr * 0.98f, hr * 0.98f, hr * 0.98f);
        rnStroke.setColor(0x78D9A441);
        rnStroke.setStrokeWidth(Math.max(0.9f, hr * 0.022f));
        for (int i = 0; i < 28; i++) c.drawArc(rnRect, i * 12.86f, 7.2f, false, rnStroke);
        rnStroke.setColor(0xA6E8B44A);
        rnStroke.setStrokeWidth(Math.max(1.2f, hr * 0.032f));
        c.drawCircle(0, 0, hr * 0.70f, rnStroke);
        rnStroke.setColor(0xA0E4525C);
        rnStroke.setStrokeWidth(Math.max(1f, hr * 0.026f));
        rnRect.set(-hr * 0.52f, -hr * 0.52f, hr * 0.52f, hr * 0.52f);
        for (int i = 0; i < 18; i++) c.drawArc(rnRect, i * 20f, 11.5f, false, rnStroke);
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4.0;
            float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
            boolean longRay = (i % 2 == 0);
            float r1 = hr * 0.66f;
            float r2 = hr * (longRay ? 0.985f : 0.86f);
            rnStroke.setColor(longRay ? 0xE6F3D28A : 0xB3D9A441);
            rnStroke.setStrokeWidth(Math.max(1.2f, hr * (longRay ? 0.036f : 0.026f)));
            c.drawLine(ca * r1, sa * r1, ca * r2, sa * r2, rnStroke);
            float dx = ca * r2, dy = sa * r2, ds = hr * (longRay ? 0.055f : 0.036f);
            rnPaint.setColor(longRay ? 0xFFFFE4A4 : 0xFFE2B158);
            rnPath.reset();
            rnPath.moveTo(dx, dy - ds); rnPath.lineTo(dx + ds, dy);
            rnPath.lineTo(dx, dy + ds); rnPath.lineTo(dx - ds, dy); rnPath.close();
            c.drawPath(rnPath, rnPaint);
        }
        c.restoreToCount(ss);
        float sunR = hr * 0.55f * (1f + 0.025f * pulse);
        rnPaint.setAlpha(255);
        rnPaint.setShader(new RadialGradient(sunCx - sunR * 0.24f, sunCy - sunR * 0.28f, sunR * 1.42f,
                new int[]{0xFFFFFBE8, 0xFFFFEEA8, 0xFFFFC15A, 0xFFFF8A3C, 0xFFD63A28, 0xFF7C111C},
                new float[]{0f, 0.20f, 0.44f, 0.66f, 0.86f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(sunCx, sunCy, sunR, rnPaint);
        rnPaint.setShader(null);
        rnStroke.setStyle(Paint.Style.STROKE);
        rnStroke.setColor(0xB3FFF6DE);
        rnStroke.setStrokeWidth(Math.max(0.9f, hr * 0.022f));
        rnRect.set(sunCx - sunR * 0.66f, sunCy - sunR * 0.66f, sunCx + sunR * 0.66f, sunCy + sunR * 0.66f);
        for (int i = 0; i < 12; i++) c.drawArc(rnRect, i * 30f + (float) Math.toDegrees(spin) * 0.4f, 17f, false, rnStroke);
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setColor(0x80FFFCE8);
        c.drawCircle(sunCx - sunR * 0.20f, sunCy - sunR * 0.24f, sunR * 0.34f, rnPaint);
        rnPaint.setAlpha(255);
        rnStroke.setAlpha(255);
    }

    private void drawRonovaWeather(Canvas c) {
        float W = getWidth(), H = getHeight();
        String tempRaw = weatherTemp == null ? "" : weatherTemp.trim();
        String num = tempRaw.replace("°", "").replace("℃", "").trim();
        if (num.isEmpty()) num = "--";
        String cond = weatherCond == null ? "" : weatherCond;
        String air = weatherAir == null ? "" : weatherAir;
        String condLine = cond;
        if (!air.isEmpty()) condLine = cond.isEmpty() ? ("空气" + air) : (cond + " · 空气" + air);

        if (sz == SZ_SMALL) {
            drawRnLabel(c, W * 0.12f, H * 0.225f, "天气", null, Math.max(7f, W * 0.078f));
            rnCloud(c, W * 0.66f, H * 0.13f, W * 0.24f, H * 0.16f, 0xD9D7B47A, Math.max(1f, W * 0.012f));
            rnFoilGold(c, num, W * 0.12f, H * 0.687f, W * 0.30f, Paint.Align.LEFT, true);
            rnText.setShader(null);
            rnText.setTypeface(Typeface.DEFAULT);
            rnText.setTextSize(Math.max(6.5f, W * 0.062f));
            rnText.setTextAlign(Paint.Align.LEFT);
            rnText.setColor(RN_DIM);
            rnText.setLetterSpacing(0.08f);
            c.drawText(TextUtils.ellipsize(condLine, rnText, W * 0.78f, TextUtils.TruncateAt.END).toString(),
                    W * 0.12f, H * 0.89f, rnText);
            rnText.setLetterSpacing(0f);
            return;
        }

        if (sz == SZ_WIDE) {
            // 4×2 宽版日轮天象：左金箔大温度 + 右日轮八芒法阵 + 暗云浮日 + 底部天气信息
            float padX = W * 0.052f;
            drawRnLabel(c, padX, H * 0.13f, "天气", "HYDRO",
                    Math.max(8f, Math.min(W * 0.020f, H * 0.046f)));
            if (!wbCity.isEmpty()) {
                rnText.setTypeface(Typeface.DEFAULT);
                rnText.setTextAlign(Paint.Align.LEFT);
                rnText.setTextSize(Math.max(8f, Math.min(W * 0.018f, H * 0.042f)));
                rnText.setLetterSpacing(0.18f);
                rnText.setColor(RN_DIM2);
                rnText.setShader(null);
                c.drawText(wbCity, padX, H * 0.245f, rnText);
                rnText.setLetterSpacing(0f);
            }
            float hr = Math.min(H * 0.33f, W * 0.16f);
            float sunCx = W * 0.80f;
            float sunCy = H * 0.43f;
            rnDrawSunWheel(c, sunCx, sunCy, hr, designPhase);
            float bob = (float) Math.sin(designPhase * Math.PI * 2.0 + 0.9) * H * 0.012f;
            rnCloudDark(c, sunCx - hr * 1.25f, sunCy + hr * 0.08f + bob,
                    hr * 1.55f, hr * 0.86f, Math.max(1.2f, hr * 0.024f));
            // 左侧大温度金箔
            float ts = Math.min(W * 0.17f, H * 0.42f);
            float tbase = H * 0.66f;
            rnFoilGold(c, num, padX, tbase, ts, Paint.Align.LEFT, true);
            rnText.setShader(null);
            rnText.setTypeface(Typeface.create("serif", Typeface.NORMAL));
            rnText.setTextSize(ts);
            rnText.setLetterSpacing(0f);
            float nw = rnText.measureText(num);
            rnText.setTypeface(Typeface.DEFAULT);
            rnText.setTextSize(ts * 0.34f);
            rnText.setColor(0xD9FFE4A4);
            rnText.setTextAlign(Paint.Align.LEFT);
            c.drawText("°", padX + nw + W * 0.004f, tbase - ts * 0.48f, rnText);
            // 左下菱形点 + 天气状况
            float cs = Math.max(8f, Math.min(W * 0.034f, H * 0.068f));
            float cy = H * 0.90f;
            float dsz = cs * 0.42f;
            rnPaint.setStyle(Paint.Style.FILL);
            rnPaint.setShader(null);
            rnPaint.setColor(RN_GOLD);
            rnPath.reset();
            rnPath.moveTo(padX, cy - cs * 0.42f - dsz); rnPath.lineTo(padX + dsz, cy - cs * 0.42f);
            rnPath.lineTo(padX, cy - cs * 0.42f + dsz); rnPath.lineTo(padX - dsz, cy - cs * 0.42f); rnPath.close();
            c.drawPath(rnPath, rnPaint);
            rnText.setTypeface(Typeface.DEFAULT);
            rnText.setTextSize(cs);
            rnText.setLetterSpacing(0.16f);
            rnText.setColor(0xFFEAD2A6);
            rnText.setTextAlign(Paint.Align.LEFT);
            c.drawText(TextUtils.ellipsize(condLine, rnText, W * 0.34f, TextUtils.TruncateAt.END).toString(),
                    padX + cs * 0.85f, cy, rnText);
            // 右下今日高低温
            float rsz = Math.max(7.5f, Math.min(W * 0.028f, H * 0.058f));
            rnText.setTextAlign(Paint.Align.RIGHT);
            rnText.setTextSize(rsz);
            rnText.setLetterSpacing(0.10f);
            String hi = wbHigh.isEmpty() ? "—" : wbHigh;
            String lo = wbLow.isEmpty() ? "—" : wbLow;
            rnText.setColor(0xFFC9A66C);
            c.drawText("最高 " + hi, W - padX, H * 0.825f, rnText);
            rnText.setColor(0xFFE07A66);
            c.drawText("最低 " + lo, W - padX, H * 0.935f, rnText);
            rnText.setTextAlign(Paint.Align.LEFT);
            rnText.setLetterSpacing(0f);
            return;
        }

        // 2×2 主设计稿：日轮天象（左金箔大温度 + 右旋转八芒刻度环与日轮 + 暗云浮日）
        drawRnLabel(c, W * 0.07f, H * 0.115f, "天气", "HYDRO", Math.max(7.5f, W * 0.038f));
        float hr = W * 0.285f;
        float sunCx = W - hr;
        float sunCy = H * 0.455f;
        rnDrawSunWheel(c, sunCx, sunCy, hr, designPhase);
        // 暗云浮日（上下浮动）
        float bob = (float) Math.sin(designPhase * Math.PI * 2.0 + 0.9) * H * 0.010f;
        rnCloudDark(c, W * 0.415f, H * 0.505f + bob, W * 0.43f, H * 0.25f, Math.max(1.2f, W * 0.0075f));
        // 左侧大温度：金箔衬线
        float ts = W * 0.30f;
        float tbase = H * 0.60f;
        rnFoilGold(c, num, W * 0.06f, tbase, ts, Paint.Align.LEFT, true);
        rnText.setShader(null);
        rnText.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        rnText.setTextSize(ts);
        rnText.setLetterSpacing(0f);
        float nw = rnText.measureText(num);
        rnText.setTypeface(Typeface.DEFAULT);
        rnText.setTextSize(W * 0.12f);
        rnText.setColor(0xD9FFE4A4);
        rnText.setTextAlign(Paint.Align.LEFT);
        c.drawText("°", W * 0.06f + nw + W * 0.004f, tbase - ts * 0.48f, rnText);
        // 左下：菱形点 + 晴 · 空气优
        float cy = H * 0.928f;
        float dsz = Math.max(2.2f, W * 0.018f);
        rnPaint.setColor(RN_GOLD);
        rnPath.reset();
        rnPath.moveTo(W * 0.075f, cy - dsz); rnPath.lineTo(W * 0.075f + dsz, cy);
        rnPath.lineTo(W * 0.075f, cy + dsz); rnPath.lineTo(W * 0.075f - dsz, cy); rnPath.close();
        c.drawPath(rnPath, rnPaint);
        rnText.setTypeface(Typeface.DEFAULT);
        rnText.setTextSize(Math.max(7.5f, W * 0.042f));
        rnText.setLetterSpacing(0.16f);
        rnText.setColor(0xFFEAD2A6);
        rnText.setTextAlign(Paint.Align.LEFT);
        c.drawText(TextUtils.ellipsize(condLine, rnText, W * 0.48f, TextUtils.TruncateAt.END).toString(),
                W * 0.105f, cy + W * 0.014f, rnText);
        // 右下：最高 / 最低
        float rsz = Math.max(6.8f, W * 0.032f);
        rnText.setTextAlign(Paint.Align.RIGHT);
        rnText.setTextSize(rsz);
        rnText.setLetterSpacing(0.10f);
        String hi = wbHigh.isEmpty() ? "—" : wbHigh;
        String lo = wbLow.isEmpty() ? "—" : wbLow;
        rnText.setColor(0xFFC9A66C);
        c.drawText("最高 " + hi, W - W * 0.062f, H * 0.80f, rnText);
        rnText.setColor(0xFFE07A66);
        c.drawText("最低 " + lo, W - W * 0.062f, H * 0.915f, rnText);
        rnText.setTextAlign(Paint.Align.LEFT);
        rnText.setLetterSpacing(0f);
    }

    private void drawRonovaGallery(Canvas c) {
        float W = getWidth(), H = getHeight();
        Bitmap[] pics = galleryPics;
        boolean has = pics != null && pics.length > 0;
        if (has) {
            if (sz == SZ_SMALL) {
                if (pics[0] != null && !pics[0].isRecycled()) {
                    rnRect.set(0, 0, W, H);
                    iconPaint.setAlpha(255);
                    drawCenterCrop(c, pics[0], rnRect, srcRect);
                }
            } else {
                int n = Math.min(pics.length, 4);
                int cols = (sz == SZ_WIDE && n >= 4) ? 4 : Math.min(n, 2);
                int rows = (n + cols - 1) / cols;
                float gap = Math.max(2f, 2f * dens);
                float cw = (W - gap * (cols - 1)) / cols;
                float ch = (H - gap * (rows - 1)) / rows;
                for (int i = 0; i < n; i++) {
                    Bitmap b = pics[i];
                    if (b == null || b.isRecycled()) continue;
                    int col = i % cols, row = i / cols;
                    rnRect.set(col * (cw + gap), row * (ch + gap),
                            col * (cw + gap) + cw, row * (ch + gap) + ch);
                    iconPaint.setAlpha(255);
                    drawCenterCrop(c, b, rnRect, srcRect);
                }
            }
            // 底部压暗渐变 + 金箔「图库」
            rnPaint.setStyle(Paint.Style.FILL);
            rnPaint.setShader(new LinearGradient(0, H * 0.34f, 0, H,
                    new int[]{0x100A0307, 0xE60A0307, 0xFF0B0304},
                    new float[]{0f, 0.72f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, rnPaint);
            rnPaint.setShader(null);
            float ls = sz == SZ_SMALL ? W * 0.116f
                    : (sz == SZ_WIDE ? Math.min(W * 0.052f, H * 0.105f) : Math.min(W * 0.072f, H * 0.088f));
            float lx = sz == SZ_SMALL ? W * 0.105f : W * 0.062f;
            float ly = sz == SZ_SMALL ? H - H * 0.10f : H - H * 0.085f;
            rnFoilGold(c, "图库", lx, ly, ls, Paint.Align.LEFT, true);
            return;
        }
        // 无照片：玻璃底 + 照片线稿 + 名称
        drawRonovaGlyph(c, "图库", 9);
    }

    private void drawRonovaCalendar(Canvas c) {
        float W = getWidth(), H = getHeight();
        java.util.Calendar cal = java.util.Calendar.getInstance();
        int month = cal.get(java.util.Calendar.MONTH) + 1;
        int day = cal.get(java.util.Calendar.DAY_OF_MONTH);
        String[] wk = {"日", "一", "二", "三", "四", "五", "六"};
        String week = "周" + wk[cal.get(java.util.Calendar.DAY_OF_WEEK) - 1];
        float pulse = 0.5f + 0.5f * (float) Math.sin(designPhase * Math.PI * 2.0);

        if (sz == SZ_SMALL) {
            drawRnLabel(c, W * 0.12f, H * 0.225f, "日历", null, Math.max(7f, W * 0.078f));
            rnSeal(c, W * 0.44f, H * 0.49f, W * 0.33f,
                    designPhase * (float) (Math.PI / 4.0), 34);
            rnCrescent(c, W * 0.82f, H * 0.29f, W * 0.29f, pulse);
            rnFoilGold(c, String.valueOf(day), W * 0.115f, H * 0.68f, W * 0.355f, Paint.Align.LEFT, true);
            rnText.setShader(null);
            rnText.setTypeface(Typeface.DEFAULT);
            rnText.setTextAlign(Paint.Align.LEFT);
            rnText.setTextSize(Math.max(6.5f, W * 0.066f));
            rnText.setLetterSpacing(0.16f);
            rnText.setColor(RN_DIM);
            c.drawText(month + " 月 · " + week, W * 0.12f, H * 0.895f, rnText);
            rnText.setLetterSpacing(0f);
            return;
        }
        if (sz == SZ_MEDIUM) {
            float pad = W * 0.075f;
            drawRnLabel(c, pad, H * 0.115f, "日历", null, Math.max(8f, W * 0.04f));
            rnCrescent(c, W - pad - W * 0.055f, H * 0.075f, W * 0.13f, pulse);
            rnText.setTypeface(Typeface.create("serif", Typeface.NORMAL));
            rnText.setTextAlign(Paint.Align.RIGHT);
            rnText.setTextSize(Math.max(9f, W * 0.052f));
            rnText.setColor(RN_DIM);
            rnText.setShader(null);
            rnText.setLetterSpacing(0.08f);
            c.drawText(month + " 月", W - pad - W * 0.155f, H * 0.118f, rnText);
            rnText.setLetterSpacing(0f);
            rnText.setTextAlign(Paint.Align.LEFT);
            rnMonthGrid(c, pad, H * 0.175f, W - pad, H * 0.875f, cal);
            return;
        }
        // 4×2：左大日 + 右月历
        float pad = W * 0.05f;
        drawRnLabel(c, pad, H * 0.135f, "日历", null, Math.max(8.5f, Math.min(W * 0.021f, H * 0.048f)));
        rnSeal(c, pad + H * 0.28f, H * 0.46f, H * 0.30f,
                designPhase * (float) (Math.PI / 4.0), 30);
        float ds = Math.min(H * 0.40f, W * 0.165f);
        rnFoilGold(c, String.valueOf(day), pad, H * 0.615f, ds, Paint.Align.LEFT, true);
        rnText.setShader(null);
        rnText.setTypeface(Typeface.DEFAULT);
        rnText.setTextAlign(Paint.Align.LEFT);
        rnText.setTextSize(Math.max(8f, Math.min(W * 0.024f, H * 0.05f)));
        rnText.setLetterSpacing(0.18f);
        rnText.setColor(RN_DIM);
        c.drawText(month + " 月 · " + week, pad * 1.08f, H * 0.80f, rnText);
        rnText.setLetterSpacing(0f);
        rnMonthGrid(c, W * 0.37f, H * 0.13f, W - pad, H * 0.875f, cal);
    }

    private void rnMonthGrid(Canvas c, float left, float top, float right, float bottom, java.util.Calendar cal) {
        int today = cal.get(java.util.Calendar.DAY_OF_MONTH);
        float gridW = right - left;
        float cellW = gridW / 7f;
        float hdrH = (bottom - top) * 0.13f;
        String[] wk = {"一", "二", "三", "四", "五", "六", "日"};
        rnText.setTypeface(Typeface.DEFAULT);
        rnText.setTextAlign(Paint.Align.CENTER);
        rnText.setTextSize(Math.min(cellW * 0.52f, hdrH * 0.55f));
        rnText.setLetterSpacing(0f);
        rnText.setShader(null);
        float hb = top + hdrH * 0.74f;
        for (int i = 0; i < 7; i++) {
            rnText.setColor(i >= 5 ? 0xB3E07A66 : 0x99B99763);
            c.drawText(wk[i], left + cellW * (i + 0.5f), hb, rnText);
        }
        java.util.Calendar first = (java.util.Calendar) cal.clone();
        first.set(java.util.Calendar.DAY_OF_MONTH, 1);
        int offset = (first.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7;
        int days = cal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH);
        int rows = Math.max(5, (offset + days + 6) / 7);
        float gridTop = top + hdrH + 1.5f * dens;
        float rowH = (bottom - gridTop) / rows;
        float maxR = Math.min(cellW, rowH) * 0.41f;
        float fs = Math.min(cellW * 0.46f, rowH * 0.48f);
        for (int d = 1; d <= days; d++) {
            int idx = offset + d - 1;
            int rr = idx / 7, col = idx % 7;
            float cx = left + cellW * (col + 0.5f);
            float cy = gridTop + rowH * (rr + 0.5f);
            if (d == today) {
                rnPaint.setStyle(Paint.Style.FILL);
                rnPaint.setShader(new LinearGradient(cx - maxR, cy - maxR, cx + maxR, cy + maxR,
                        new int[]{0xFFE4525C, 0xFFB01223, 0xFF7C0D18},
                        new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                c.drawCircle(cx, cy, maxR, rnPaint);
                rnPaint.setShader(null);
                rnStroke.setStyle(Paint.Style.STROKE);
                rnStroke.setShader(null);
                rnStroke.setStrokeWidth(Math.max(1f, dens * 0.8f));
                rnStroke.setColor(0xCCD9A441);
                c.drawCircle(cx, cy, maxR, rnStroke);
                rnText.setColor(0xFFFFF8E2);
            } else {
                rnText.setColor(col >= 5 ? 0xB3D9B27A : 0xE6F5E3BD);
            }
            rnText.setTextSize(fs);
            rnText.setTextAlign(Paint.Align.CENTER);
            c.drawText(String.valueOf(d), cx, cy + fs * 0.35f, rnText);
        }
        rnText.setTextAlign(Paint.Align.LEFT);
        rnPaint.setAlpha(255);
        rnStroke.setAlpha(255);
        rnText.setAlpha(255);
    }

    private void drawRonovaContacts(Canvas c) {
        float W = getWidth(), H = getHeight();
        int n = contactRows == null ? 0 : contactRows.length;
        if (sz == SZ_SMALL) {
            drawRnLabel(c, W * 0.12f, H * 0.225f, "联系人", null, Math.max(6.4f, W * 0.066f));
            rnSeal(c, W * 0.50f, H * 0.51f, W * 0.33f,
                    designPhase * (float) (Math.PI / 4.0), 32);
            drawRnGlyph(c, 10, W * 0.50f, H * 0.52f, W * 0.36f, 0xFFEDC47C, Math.max(1.1f, W * 0.012f));
            rnText.setTypeface(Typeface.DEFAULT);
            rnText.setTextAlign(Paint.Align.LEFT);
            rnText.setTextSize(Math.max(6.2f, W * 0.062f));
            rnText.setLetterSpacing(0.16f);
            rnText.setColor(RN_DIM);
            rnText.setShader(null);
            String sub = n > 0 ? (n + " 位常联") : (contactsGranted ? "暂无联系人" : "点击授权");
            c.drawText(TextUtils.ellipsize(sub, rnText, W * 0.80f, TextUtils.TruncateAt.END).toString(),
                    W * 0.12f, H * 0.895f, rnText);
            rnText.setLetterSpacing(0f);
            return;
        }
        float pad = W * 0.075f;
        drawRnLabel(c, pad, H * 0.115f, "联系人", "DENDRO",
                Math.max(8f, Math.min(W * 0.04f, H * 0.045f)));
        if (n == 0) {
            rnSeal(c, W * 0.5f, H * 0.47f, Math.min(W, H) * 0.22f,
                    designPhase * (float) (Math.PI / 4.0), 36);
            drawRnGlyph(c, 10, W * 0.5f, H * 0.47f, Math.min(W, H) * 0.22f,
                    0xCCEDC47C, Math.max(1.4f, W * 0.012f));
            rnText.setTypeface(Typeface.DEFAULT);
            rnText.setTextAlign(Paint.Align.CENTER);
            rnText.setTextSize(Math.max(8f, W * 0.045f));
            rnText.setLetterSpacing(0.16f);
            rnText.setColor(RN_DIM2);
            rnText.setShader(null);
            c.drawText(contactsGranted ? "暂无联系人" : "点击授权读取联系人", W * 0.5f, H * 0.80f, rnText);
            rnText.setTextAlign(Paint.Align.LEFT);
            rnText.setLetterSpacing(0f);
            return;
        }
        float bigSize = Math.min(W * 0.20f, H * 0.21f);
        rnFoilGold(c, String.valueOf(n), pad, H * 0.46f, bigSize, Paint.Align.LEFT, true);
        rnText.setShader(null);
        rnText.setTypeface(Typeface.DEFAULT);
        rnText.setTextAlign(Paint.Align.LEFT);
        rnText.setTextSize(Math.max(8f, Math.min(W * 0.040f, H * 0.042f)));
        rnText.setLetterSpacing(0.18f);
        rnText.setColor(RN_DIM);
        c.drawText("位常联", pad * 1.08f, H * 0.56f, rnText);
        rnText.setLetterSpacing(0f);
        int show = Math.min(n, sz == SZ_WIDE ? 3 : 2);
        float listTop = H * 0.635f;
        float rowStep = (H * 0.34f) / Math.max(2, show);
        float nameSize = Math.max(8.5f, Math.min(W * 0.045f, H * 0.05f));
        float phoneSize = nameSize * 0.80f;
        float right = W - pad;
        for (int i = 0; i < show; i++) {
            String row = contactRows[i] == null ? "" : contactRows[i];
            String[] parts = row.split("\\|", 2);
            String name = parts.length > 0 ? parts[0] : row;
            String phone = parts.length > 1 ? parts[1] : "";
            float y = listTop + i * rowStep;
            rnText.setTypeface(Typeface.DEFAULT);
            rnText.setTextSize(nameSize);
            rnText.setLetterSpacing(0.08f);
            rnText.setColor(0xFFFFF1C4);
            rnText.setTextAlign(Paint.Align.LEFT);
            c.drawText(TextUtils.ellipsize(name, rnText, (W - pad * 2) * 0.56f, TextUtils.TruncateAt.END).toString(),
                    pad, y, rnText);
            rnText.setTextSize(phoneSize);
            rnText.setLetterSpacing(0.06f);
            rnText.setColor(RN_DIM2);
            rnText.setTextAlign(Paint.Align.RIGHT);
            c.drawText(TextUtils.ellipsize(phone, rnText, (W - pad * 2) * 0.40f, TextUtils.TruncateAt.END).toString(),
                    right, y, rnText);
            rnText.setTextAlign(Paint.Align.LEFT);
            if (i < show - 1) {
                rnPaint.setStyle(Paint.Style.FILL);
                rnPaint.setShader(null);
                rnPaint.setColor(0x2ED9A441);
                c.drawRect(pad, y + nameSize * 0.52f, W - pad, y + nameSize * 0.52f + Math.max(1f, dens * 0.7f), rnPaint);
            }
        }
        rnText.setLetterSpacing(0f);
    }

    /** RONOVA v8 播放态（2×2 / 4×2）：正在播放小标 + 金环圆形唱片封面 + 金箔标题 + 金红律动条 + 金环播放键 */
    private void drawRonovaPlayer(Canvas c) {
        float W = getWidth(), H = getHeight();
        boolean wide = sz == SZ_WIDE;
        float pad = W * (wide ? 0.048f : 0.076f);
        float lb = Math.max(7.5f, Math.min(W * 0.038f, H * 0.045f));
        drawRnLabel(c, pad, H * 0.115f, "正在播放", "MUSIC", lb);
        float coverS = wide ? Math.min(H * 0.56f, W * 0.26f) : Math.min(W * 0.26f, H * 0.30f);
        float coverX = pad, coverY = wide ? H * 0.27f : H * 0.195f;
        float ccx = coverX + coverS * 0.5f, ccy = coverY + coverS * 0.5f;
        float crad = coverS * 0.5f;
        // 唱片外柔光（赤红 + 金）
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setShader(new RadialGradient(ccx, ccy, crad * 1.38f,
                new int[]{0x55C4182A, 0x38D9A441, 0x00000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(ccx, ccy, crad * 1.38f, rnPaint);
        rnPaint.setShader(null);
        rnRect.set(coverX, coverY, coverX + coverS, coverY + coverS);
        rnPath.reset();
        rnPath.addCircle(ccx, ccy, crad, Path.Direction.CW);
        int save = c.save();
        c.clipPath(rnPath);
        boolean artOk = npArt != null && !npArt.isRecycled();
        if (artOk) {
            iconPaint.setAlpha(255);
            drawCenterCrop(c, npArt, rnRect, npArtSrc);
        } else {
            rnPaint.setShader(new RadialGradient(ccx - crad * 0.25f, ccy - crad * 0.30f, crad * 1.4f,
                    new int[]{0xFF6E1420, 0xFF2C0A10, 0xFF0C0305},
                    new float[]{0f, 0.56f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(rnRect, rnPaint);
            rnPaint.setShader(null);
            if (icon != null && !icon.isRecycled()) {
                float is = coverS * 0.46f;
                float il = ccx - is / 2f, it = ccy - is / 2f;
                rnRect.set(il, it, il + is, it + is);
                iconPaint.setAlpha(255);
                c.drawBitmap(icon, null, rnRect, iconPaint);
            }
        }
        // 唱片内圈细纹
        rnStroke.setStyle(Paint.Style.STROKE);
        rnStroke.setShader(null);
        rnStroke.setColor(0x40FFF1C4);
        rnStroke.setStrokeWidth(Math.max(0.8f, dens * 0.7f));
        c.drawCircle(ccx, ccy, crad * 0.44f, rnStroke);
        c.drawCircle(ccx, ccy, crad * 0.68f, rnStroke);
        c.restoreToCount(save);
        // 双金环
        rnStroke.setStyle(Paint.Style.STROKE);
        rnStroke.setShader(null);
        rnStroke.setStrokeCap(Paint.Cap.ROUND);
        rnStroke.setColor(0xE6D9A441);
        rnStroke.setStrokeWidth(Math.max(1.5f, coverS * 0.055f));
        c.drawCircle(ccx, ccy, crad, rnStroke);
        rnStroke.setColor(0x66D9A441);
        rnStroke.setStrokeWidth(Math.max(0.9f, coverS * 0.022f));
        c.drawCircle(ccx, ccy, crad * 0.82f, rnStroke);
        rnRect.set(ccx - crad, ccy - crad, ccx + crad, ccy + crad);
        rnStroke.setColor(0x99FFF1C4);
        rnStroke.setStrokeWidth(Math.max(1f, coverS * 0.038f));
        c.drawArc(rnRect, 198f, 58f, false, rnStroke);

        // 标题 / 艺人
        float tx = coverX + coverS + (wide ? H * 0.06f : W * 0.047f);
        float maxTw = W - tx - pad * 0.5f;
        float titleS = wide ? Math.min(H * 0.155f, W * 0.062f) : Math.min(W * 0.089f, H * 0.098f);
        rnText.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        rnText.setTextAlign(Paint.Align.LEFT);
        rnText.setTextSize(titleS);
        rnText.setLetterSpacing(0.06f);
        rnText.setColor(0xFFFFF1C4);
        rnText.setShader(null);
        rnText.clearShadowLayer();
        String tt = npTitle == null ? "" : npTitle;
        float titleBase = coverY + coverS * (wide ? 0.48f : 0.44f);
        String titleShown = TextUtils.ellipsize(tt, rnText, maxTw, TextUtils.TruncateAt.END).toString();
        rnFoilGold(c, titleShown, tx, titleBase, titleS, Paint.Align.LEFT, true);
        float subS = Math.max(7f, titleS * 0.41f);
        rnText.setShader(null);
        rnText.setTypeface(Typeface.DEFAULT);
        rnText.setTextSize(subS);
        rnText.setLetterSpacing(0.2f);
        rnText.setColor(0xFFB08A4E);
        String sub = (npArtist == null || npArtist.isEmpty()) ? "未知艺术家" : npArtist;
        c.drawText(TextUtils.ellipsize(sub, rnText, maxTw, TextUtils.TruncateAt.END).toString(),
                tx, titleBase + subS * 1.9f, rnText);
        rnText.setLetterSpacing(0f);

        // 金环播放/暂停圆钮（右下）
        float btnR = wide ? Math.min(H * 0.13f, W * 0.055f) : W * 0.064f;
        float btnCx = W - pad - btnR;
        float btnCy = H - (wide ? H * 0.14f : H * 0.20f) - btnR;
        if (npPlaying) {
            float pr = btnR * (1.08f + 0.28f * npPulse);
            rnStroke.setStyle(Paint.Style.STROKE);
            rnStroke.setShader(null);
            rnStroke.setColor(rnWithAlpha(RN_GOLD, (int) (130 * (1f - npPulse))));
            rnStroke.setStrokeWidth(Math.max(1f, dens * 1.1f));
            c.drawCircle(btnCx, btnCy, pr, rnStroke);
        }
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setShader(new RadialGradient(btnCx - btnR * 0.30f, btnCy - btnR * 0.32f, btnR * 1.6f,
                new int[]{0xFF3A0A12, 0xFF180608, 0xFF0B0304},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(btnCx, btnCy, btnR, rnPaint);
        rnPaint.setShader(null);
        rnStroke.setStyle(Paint.Style.STROKE);
        rnStroke.setShader(null);
        rnStroke.setColor(0xE6D9A441);
        rnStroke.setStrokeWidth(Math.max(1.3f, btnR * 0.10f));
        rnStroke.setStrokeCap(Paint.Cap.ROUND);
        c.drawCircle(btnCx, btnCy, btnR, rnStroke);
        rnStroke.setColor(0x59FFF1C4);
        rnStroke.setStrokeWidth(Math.max(0.8f, btnR * 0.045f));
        c.drawCircle(btnCx, btnCy, btnR * 0.78f, rnStroke);
        rnPaint.setColor(0xFFFFE4A4);
        if (npPlaying) {
            float bw = btnR * 0.19f, bh = btnR * 0.60f, gap2 = btnR * 0.17f;
            float rr = bw * 0.5f;
            rnRect.set(btnCx - gap2 - bw, btnCy - bh, btnCx - gap2, btnCy + bh);
            c.drawRoundRect(rnRect, rr, rr, rnPaint);
            rnRect.set(btnCx + gap2, btnCy - bh, btnCx + gap2 + bw, btnCy + bh);
            c.drawRoundRect(rnRect, rr, rr, rnPaint);
        } else {
            rnPath.reset();
            rnPath.moveTo(btnCx - btnR * 0.20f, btnCy - btnR * 0.35f);
            rnPath.lineTo(btnCx + btnR * 0.42f, btnCy);
            rnPath.lineTo(btnCx - btnR * 0.20f, btnCy + btnR * 0.35f);
            rnPath.close();
            c.drawPath(rnPath, rnPaint);
        }

        // 12 根金红渐变律动条（底对齐）
        float barL = pad, barR = W - pad;
        float barMaxH = wide ? H * 0.15f : H * 0.105f;
        float barBase = H * (wide ? 0.86f : 0.915f);
        float avail = barR - barL;
        float gapB = Math.max(2f * dens, avail * 0.013f);
        int bars = RN_EQ_PATTERN.length;
        float bw2 = (avail - gapB * (bars - 1)) / bars;
        float phase = npPulse * (float) (Math.PI * 2);
        float topY = barBase - barMaxH;
        rnPaint.setShader(new LinearGradient(0, topY, 0, barBase,
                new int[]{0xFFFFE4A4, 0xFFD9A441, 0xFFB01223},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        for (int i = 0; i < bars; i++) {
            float hf = RN_EQ_PATTERN[i];
            if (npPlaying) {
                hf *= 0.62f + 0.38f * (float) Math.abs(Math.sin(phase * 1.7f + i * 0.83f));
            } else {
                hf *= 0.45f;
            }
            float bh2 = Math.max(barMaxH * 0.22f, barMaxH * hf);
            float bx = barL + i * (bw2 + gapB);
            float r2 = Math.min(bw2 * 0.5f, 2f * dens);
            rnRect.set(bx, barBase - bh2, bx + bw2, barBase);
            c.drawRoundRect(rnRect, r2, r2, rnPaint);
        }
        rnPaint.setShader(null);

        btnPlay.set(btnCx - btnR * 1.45f, btnCy - btnR * 1.45f, btnCx + btnR * 1.45f, btnCy + btnR * 1.45f);
        btnPrev.setEmpty();
        btnNext.setEmpty();
        progressBar.set(barL, topY, barR, barBase + 4f * dens);
    }

    private void drawRonovaClock(Canvas c, java.util.Calendar cal, int hh, int mm) {
        float W = getWidth(), H = getHeight(), d = dens;
        int minuteKey = hh * 60 + mm;
        if (minuteKey != rnClockMinuteKey) {
            rnClockMinuteKey = minuteKey;
            rnClockTime = String.format(java.util.Locale.US, "%02d:%02d", hh, mm);
        }
        int month = cal.get(java.util.Calendar.MONTH) + 1;
        int day = cal.get(java.util.Calendar.DAY_OF_MONTH);
        int ymdKey = cal.get(java.util.Calendar.YEAR) * 10000 + month * 100 + day;
        if (ymdKey != rnClockYmdKey) {
            rnClockYmdKey = ymdKey;
            rnClockMonthDay = month + " 月 " + day + " 日";
            rnClockWeek = "周" + RN_WEEK_CN[cal.get(java.util.Calendar.DAY_OF_WEEK) - 1];
            rnClockDateWeek = rnClockMonthDay + " · " + rnClockWeek;
        }
        String time = rnClockTime;
        float pulse = 0.5f + 0.5f * (float) Math.sin(designPhase * 2.0 * Math.PI);

        if (sz == SZ_SMALL) {
            drawRnLabel(c, W * 0.12f, H * 0.225f, "时刻", null, Math.max(7f, W * 0.078f));
            rnCrescent(c, W * 0.82f, H * 0.245f, W * 0.27f, pulse);
            rnSparkle(c, W * 0.56f, H * 0.17f, W * 0.03f, 0xBFFFE4A4);
            rnFoilGold(c, time, W * 0.12f, H * 0.70f, W * 0.265f, Paint.Align.LEFT, true);
            rnText.setShader(null);
            rnText.setTypeface(Typeface.DEFAULT);
            rnText.setTextAlign(Paint.Align.LEFT);
            rnText.setTextSize(Math.max(6.5f, W * 0.064f));
            rnText.setLetterSpacing(0.12f);
            rnText.setColor(RN_DIM);
            c.drawText(rnClockMonthDay, W * 0.12f, H * 0.895f, rnText);
            rnText.setLetterSpacing(0f);
            return;
        }
        if (sz == SZ_MEDIUM) {
            drawRnLabel(c, W * 0.078f, H * 0.115f, "时刻", "HOROLOGIUM", Math.max(7.5f, W * 0.04f));
            float d2 = Math.min(W * 0.34f, H * 0.34f);
            rnSeal(c, W * 0.79f, H * 0.39f, d2 * 0.55f, designPhase * (float) (Math.PI / 4.0), 120);
            rnCrescent(c, W * 0.80f, H * 0.255f, d2 * 0.72f, pulse);
            rnSparkle(c, W * 0.60f, H * 0.17f, d2 * 0.055f, 0xD9FFE4A4);
            rnSparkle(c, W * 0.88f, H * 0.43f, d2 * 0.04f, 0x99FFE4A4);
            rnSparkle(c, W * 0.58f, H * 0.38f, d2 * 0.032f, 0x80FFE4A4);
            float ts = Math.min(W * 0.275f, H * 0.275f);
            rnFoilGold(c, time, W * 0.078f, H * 0.72f, ts, Paint.Align.LEFT, true);
            rnText.setShader(null);
            rnText.setTypeface(Typeface.DEFAULT);
            rnText.setTextAlign(Paint.Align.LEFT);
            rnText.setTextSize(Math.max(7f, W * 0.036f));
            rnText.setLetterSpacing(0.16f);
            rnText.setColor(RN_DIM);
            c.drawText(rnClockDateWeek, W * 0.078f, H * 0.90f, rnText);
            rnText.setLetterSpacing(0f);
            return;
        }
        // 4×2 主视觉：黑曜漆底斜向扫光、右侧八芒星环法阵 + 赤红法核呼吸、左侧金箔衬线大字与日期行
        float padX = Math.max(14f * d, W * 0.048f);
        float lbSize = Math.max(7.5f, Math.min(W * 0.019f, H * 0.04f));
        drawRnLabel(c, padX, H * 0.16f, "时刻", "HOROLOGIUM", lbSize);
        // 斜向扫光
        float sp = designPhase;
        float sx = -W * 0.28f + sp * W * 1.42f;
        float bwid = W * 0.075f;
        rnPath.reset();
        rnPath.moveTo(sx - bwid, 0);
        rnPath.lineTo(sx + bwid, 0);
        rnPath.lineTo(sx + bwid - H * 0.42f, H);
        rnPath.lineTo(sx - bwid - H * 0.42f, H);
        rnPath.close();
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setShader(new LinearGradient(sx - bwid, 0, sx + bwid, 0,
                new int[]{0x00FFF1C4, 0x16FFF1C4, 0x00FFF1C4},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawPath(rnPath, rnPaint);
        rnPaint.setShader(null);
        // 右侧法阵
        float sr = Math.min(H * 0.33f, W * 0.16f);
        float scx = W * 0.795f;
        float scy = H * 0.45f;
        rnPaint.setShader(new RadialGradient(scx, scy, sr * 1.42f,
                new int[]{0x3ACC2A34, 0x40C4182A, 0x1AD9A441, 0x00000000},
                new float[]{0f, 0.34f, 0.62f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(scx, scy, sr * 1.42f, rnPaint);
        rnPaint.setShader(null);
        rnSeal(c, scx, scy, sr, designPhase * (float) (Math.PI / 4.0) + 0.18f, 195);
        // 赤红法核呼吸
        float cr = sr * 0.25f * (1f + 0.08f * pulse);
        rnPaint.setShader(new RadialGradient(scx, scy, cr * 3.4f,
                new int[]{((int) (70 + 42 * pulse) << 24) | 0x00FF6A4A, 0x3AC4182A, 0x00000000},
                new float[]{0f, 0.44f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(scx, scy, cr * 3.4f, rnPaint);
        rnPaint.setShader(new RadialGradient(scx - cr * 0.35f, scy - cr * 0.38f, cr * 1.85f,
                new int[]{0xFFFFE6B4, 0xFFFF6A50, 0xFFB01423, 0xFF3B060C},
                new float[]{0f, 0.30f, 0.64f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(scx, scy, cr, rnPaint);
        rnPaint.setShader(null);
        // 星芒
        rnSparkle(c, scx - sr * 0.96f, scy - sr * 0.82f, Math.max(2.6f * d, sr * 0.095f),
                rnWithAlpha(0xFFFFE4A4, (int) (150 + 80 * pulse)));
        rnSparkle(c, scx + sr * 0.74f, scy + sr * 0.94f, Math.max(2f * d, sr * 0.072f),
                rnWithAlpha(0xFFFFE4A4, (int) (110 + 60 * (1f - pulse))));
        rnSparkle(c, scx - sr * 0.62f, scy + sr * 0.96f, Math.max(1.8f * d, sr * 0.062f), 0x99FFF1C4);
        // 金箔衬线大字
        float ts = Math.min(W * 0.215f, H * 0.44f);
        rnFoilGold(c, time, Math.max(12f * d, W * 0.045f), H * 0.80f, ts, Paint.Align.LEFT, true);
        float dateSize = Math.max(7f * d, Math.min(W * 0.0217f, H * 0.046f));
        float dateBase = H * 0.925f;
        float lineX = Math.max(14f * d, W * 0.058f);
        float lineW = W * 0.054f;
        float ly = dateBase - dateSize * 0.35f;
        rnPaint.setStyle(Paint.Style.FILL);
        rnPaint.setShader(new LinearGradient(lineX, 0, lineX + lineW, 0,
                new int[]{0xCCD9A441, 0x00D9A441}, null, Shader.TileMode.CLAMP));
        c.drawRect(lineX, ly, lineX + lineW, ly + Math.max(1f, d * 0.7f), rnPaint);
        rnPaint.setShader(null);
        rnText.setTypeface(Typeface.DEFAULT);
        rnText.setTextAlign(Paint.Align.LEFT);
        rnText.setTextSize(dateSize);
        rnText.setLetterSpacing(0.16f);
        rnText.setColor(RN_DIM);
        rnText.setShader(null);
        String date = rnClockDateWeek
                + " · 第 " + cal.get(java.util.Calendar.WEEK_OF_YEAR) + " 周";
        c.drawText(date, lineX + lineW + W * 0.021f, dateBase, rnText);
        rnText.setLetterSpacing(0f);
    }
    private void drawHand(Canvas c, float cx, float cy, float len, float deg, float w) {
        c.save(); c.translate(cx, cy); c.rotate(deg);
        designPaint.setStyle(Paint.Style.FILL);
        designPaint.setStrokeWidth(w);
        c.drawRect(-w / 2, -len, w, 0, designPaint);
        c.restore();
    }

    // ---------- CLOCK 背面：日历 + 天气 ----------
    private static float cbEase(float t) {
        if (t <= 0f) return 0f;
        if (t >= 1f) return 1f;
        float u = 1f - t;
        return 1f - u * u * u;      // cubic-out：起手快、落位稳
    }

    private void drawDesignClockBack(Canvas c) {
        float W = getWidth(), H = getHeight();
        float p = cbProgress;
        java.util.Calendar cal = cbCal != null ? cbCal : java.util.Calendar.getInstance();
        cal.setFirstDayOfWeek(java.util.Calendar.MONDAY);
        cal.setMinimalDaysInFirstWeek(4);
        if (sz == SZ_SMALL) drawClockBackSmall(c, W, H, p, cal);
        else if (sz == SZ_MEDIUM) drawClockBackMedium(c, W, H, p, cal);
        else drawClockBackWide(c, W, H, p, cal);
    }

    /** 1×1：今天几号唱主角，底部一行天气 */
    private void drawClockBackSmall(Canvas c, float W, float H, float p, java.util.Calendar cal) {
        int day = cal.get(java.util.Calendar.DAY_OF_MONTH);
        int month = cal.get(java.util.Calendar.MONTH) + 1;
        float e = cbEase(p * 1.6f);

        cbBig.setTypeface(Typeface.DEFAULT);
        cbBig.setTextAlign(Paint.Align.CENTER);
        cbBig.setTextSize(H * 0.40f);
        cbBig.setColor(pixelSkin ? 0xFF22E1FF : (candySkin ? candyInk : (whiteBase ? 0xFF0B7A79 : 0xFFFFFFFF)));
        cbBig.setAlpha((int) (255 * e));
        c.drawText(String.valueOf(day), W / 2f, H * 0.46f + H * 0.03f * (1 - e), cbBig);

        cbSmall.setTextAlign(Paint.Align.CENTER);
        cbSmall.setTypeface(Typeface.DEFAULT);
        cbSmall.setTextSize(H * 0.072f);
        cbSmall.setColor(sk(0xFFFFFFFF));
        cbSmall.setAlpha((int) (140 * e));
        c.drawText(month + "月", W / 2f, H * 0.64f, cbSmall);

        float e2 = cbEase((p - 0.18f) / 0.72f);
        drawWxIcon(c, W * 0.245f, H * 0.845f, H * 0.055f, e2, cbIcon);
        cbSmall.setTextAlign(Paint.Align.LEFT);
        cbSmall.setTextSize(H * 0.062f);
        cbSmall.setAlpha((int) (235 * e2));
        c.drawText((cbTemp.isEmpty() ? "--" : cbTemp) + " " + cbCond, W * 0.375f, H * 0.875f, cbSmall);
    }

    /** 2×2：上半月历，底部一条天气 */
    private void drawClockBackMedium(Canvas c, float W, float H, float p, java.util.Calendar cal) {
        float padX = W * 0.075f;
        float gridW = W - padX * 2f;
        int month = cal.get(java.util.Calendar.MONTH) + 1;
        int today = cal.get(java.util.Calendar.DAY_OF_MONTH);

        float e = cbEase(p * 1.5f);
        cbSmall.setTypeface(Typeface.DEFAULT);
        cbSmall.setTextAlign(Paint.Align.LEFT);
        cbSmall.setTextSize(H * 0.082f);
        cbSmall.setColor(sk(0xFFFFFFFF));
        cbSmall.setAlpha((int) (255 * e));
        String mStr = month + "月";
        c.drawText(mStr, padX, H * 0.125f, cbSmall);
        float mW = cbSmall.measureText(mStr);
        cbSmall.setTextSize(H * 0.033f);
        cbSmall.setAlpha((int) (105 * e));
        c.drawText(String.valueOf(cal.get(java.util.Calendar.YEAR)), padX + mW + W * 0.022f,
                H * 0.118f, cbSmall);

        String[] wk = {"一", "二", "三", "四", "五", "六", "日"};
        float cellW = gridW / 7f;
        cbSmall.setTypeface(Typeface.DEFAULT);
        cbSmall.setTextSize(H * 0.036f);
        cbSmall.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < 7; i++) {
            cbSmall.setColor(candySkin ? (i >= 5 ? 0xFF2457F5 : 0xFF0F172A)
                    : (i >= 5 ? 0xFFFFB0C6 : 0xFFFFFFFF));
            cbSmall.setAlpha((int) ((i >= 5 ? 150 : 100) * e));
            c.drawText(wk[i], padX + cellW * (i + 0.5f), H * 0.225f, cbSmall);
        }

        java.util.Calendar first = (java.util.Calendar) cal.clone();
        first.set(java.util.Calendar.DAY_OF_MONTH, 1);
        int offset = (first.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7;
        int days = cal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH);
        int rows = Math.max(5, (offset + days + 6) / 7);
        float gridTop = H * 0.255f;
        float rowH = (H * 0.615f - gridTop) / rows;
        float maxR = Math.min(cellW, rowH) * 0.62f;

        for (int d = 1; d <= days; d++) {
            int idx = offset + d - 1;
            int rr = idx / 7, col = idx % 7;
            float cx = padX + cellW * (col + 0.5f);
            float cy = gridTop + rowH * (rr + 0.5f);
            float ap = cbEase((p - 0.06f - rr * 0.05f) / 0.42f);
            float dy = (1 - ap) * H * 0.018f;
            if (d == today) {
                float bp = cbOvershoot((p - 0.50f) / 0.32f);
                cbPaint.setStyle(Paint.Style.FILL);
                cbPaint.setColor(moonSkin ? 0xFF7FB8F0 : (ronovaSkin ? RN_ROSE : (whiteBase ? 0xFF0F8F8E : 0xFFFFFFFF)));
                cbPaint.setAlpha((int) (255 * Math.min(1f, ap + 0.35f)));
                if (maxR * bp > 0.5f) c.drawCircle(cx, cy + dy, maxR * bp, cbPaint);
                cbSmall.setColor(moonSkin ? 0xFF081128 : (ronovaSkin ? RN_PEARL : (candySkin ? 0xFFFFFFFF : (tileColor != 0 ? tileColor : accent))));
                cbSmall.setAlpha((int) (255 * Math.min(1f, bp * 1.7f)));
            } else {
                cbSmall.setColor(sk(0xFFFFFFFF));
                cbSmall.setAlpha((int) (235 * ap));
            }
            cbSmall.setTextAlign(Paint.Align.CENTER);
            cbSmall.setTextSize(Math.min(cellW, rowH) * 0.60f);
            c.drawText(String.valueOf(d), cx, cy + dy + cbSmall.getTextSize() * 0.34f, cbSmall);
        }

        // 底部天气条
        float e2 = cbEase((p - 0.22f) / 0.78f);
        float barY = H * 0.705f;
        cbPaint.setStyle(Paint.Style.FILL);
        cbPaint.setColor(whiteBase ? 0xFF0F8F8E : 0xFFFFFFFF);
        cbPaint.setAlpha((int) (24 * e2));
        c.drawRect(padX, barY, padX + gridW * e2, barY + 1f * dens, cbPaint);

        drawWxIcon(c, padX + W * 0.075f, H * 0.855f, H * 0.062f, e2, cbIcon);
        cbSmall.setTextAlign(Paint.Align.LEFT);
        cbSmall.setTypeface(Typeface.DEFAULT);
        cbSmall.setTextSize(H * 0.078f);
        cbSmall.setColor(sk(0xFFFFFFFF));
        cbSmall.setAlpha((int) (250 * e2));
        String line = (cbTemp.isEmpty() ? "--" : cbTemp) + "  " + cbCond;
        c.drawText(line, padX + W * 0.155f, H * 0.895f, cbSmall);

        cbSmall.setTextAlign(Paint.Align.RIGHT);
        cbSmall.setTextSize(H * 0.04f);
        cbSmall.setAlpha((int) (110 * e2));
        c.drawText(cbCity, padX + gridW, H * 0.895f, cbSmall);
        cbSmall.setTextAlign(Paint.Align.LEFT);
    }

    /** 4×2：左半整月日历，右半天气 */
    /** 回弹缓动：用于今天的白圆从 0 弹出 */
    private float cbOvershoot(float t) {
        if (t <= 0f) return 0f;
        if (t >= 1f) return 1f;
        float s = 1.70f;
        t -= 1f;
        return t * t * ((s + 1f) * t + s) + 1f;
    }

    /** 四套新皮肤共用的 4×2 背面；RONOVA 继续走 0.3.160 的原绘制。 */
    private void drawClockBackWide(Canvas c, float W, float H, float p, java.util.Calendar cal) {
        if (ronovaSkin || moonSkin) {
            drawClockBackWideLegacy(c, W, H, p, cal);
            return;
        }
        boolean ink = !lightSkin && !pixelSkin && !candySkin;
        // 钴蓝秩序：4×2 时钟背面直接沿用「专业」的蓝图日历；不再回到糖果粉。
        boolean blue = lightSkin || candySkin;
        boolean pixel = pixelSkin;
        boolean candy = false;
        float d = dens;

        float padX = W * 0.050f;
        float padY = H * 0.055f;
        float leftW = W * 0.555f;
        float panelL = padX + leftW + W * 0.022f;
        float panelR = W - padX;
        float panelT = padY + H * 0.035f;
        float panelB = H - padY * 0.35f;

        int inkCol = candy ? candyInk : (pixel ? 0xFFE6F1FF : (blue ? 0xFF12233B : 0xFFE9E6E2));
        int subCol = candy ? candySub : (pixel ? 0xFF7E93B5 : (blue ? 0xFF8FA3BC : 0xFFB9A9A5));
        int accentCol = candy ? 0xFFE84A7A : (pixel ? 0xFF35E1C8 : (blue ? 0xFF2457F5 : 0xFFE0006E));

        // ── 底色 / 网格 ──
        if (blue) {
            cbRect(c, 0, 0, W, H, 0xFFFCFDFF, 255);
            cbPaint.setStyle(Paint.Style.STROKE);
            cbPaint.setStrokeWidth(Math.max(1f, 0.55f * d));
            cbPaint.setPathEffect(null);
            for (float x = 0; x < W; x += 24 * d) {
                cbPaint.setColor(0x122457F5);
                c.drawLine(x, 0, x, H, cbPaint);
            }
            for (float y = 0; y < H; y += 24 * d) {
                cbPaint.setColor(0x122457F5);
                c.drawLine(0, y, W, y, cbPaint);
            }
            for (float x = 0; x < W; x += 96 * d) {
                cbPaint.setColor(0x1C2457F5);
                c.drawLine(x, 0, x, H, cbPaint);
            }
            for (float y = 0; y < H; y += 96 * d) {
                cbPaint.setColor(0x1C2457F5);
                c.drawLine(0, y, W, y, cbPaint);
            }
        } else if (pixel) {
            cbRect(c, 0, 0, W, H, 0xFF060A12, 255);
            cbPaint.setStyle(Paint.Style.STROKE);
            cbPaint.setStrokeWidth(Math.max(1f, 0.55f * d));
            cbPaint.setColor(0x1422355A);
            for (float x = 0; x < W; x += 12 * d) c.drawLine(x, 0, x, H, cbPaint);
            for (float y = 0; y < H; y += 12 * d) c.drawLine(0, y, W, y, cbPaint);
        } else if (ink) {
            cbRect(c, 0, 0, W, H, 0xFF060606, 255);
        }

        // ── 小标题 + 编号 ──
        float e = cbEase(p * 1.7f);
        cbSmall.setTypeface(pixel ? Typeface.MONOSPACE : Typeface.DEFAULT);
        cbSmall.setTextAlign(Paint.Align.LEFT);
        cbSmall.setTextSize(H * 0.029f);
        cbSmall.setColor(subCol);
        cbSmall.setAlpha((int) (155 * e));
        c.drawText("CLOCK / BACK", padX, padY + H * 0.028f, cbSmall);
        cbSmall.setTextAlign(Paint.Align.RIGHT);
        cbSmall.setTextSize(H * 0.026f);
        cbSmall.setAlpha((int) (105 * e));
        c.drawText("4×2 · B", W - padX, padY + H * 0.028f, cbSmall);

        // ── 月份 / 年 / 周数 ──
        float mBase = padY + H * 0.195f;
        cbSmall.setTextAlign(Paint.Align.LEFT);
        cbSmall.setTypeface(candy ? Typeface.DEFAULT_BOLD : (pixel ? Typeface.MONOSPACE : Typeface.DEFAULT));
        cbSmall.setTextSize(H * 0.148f);
        cbSmall.setColor(inkCol);
        cbSmall.setAlpha((int) (255 * e));
        String mt = (cal.get(java.util.Calendar.MONTH) + 1) + "月";
        c.drawText(mt, padX, mBase, cbSmall);
        float mtW = cbSmall.measureText(mt);
        cbSmall.setTypeface(pixel ? Typeface.MONOSPACE : Typeface.DEFAULT);
        cbSmall.setTextSize(H * 0.040f);
        cbSmall.setColor(subCol);
        cbSmall.setAlpha((int) (150 * e));
        c.drawText(String.valueOf(cal.get(java.util.Calendar.YEAR)),
                padX + mtW + W * 0.012f, mBase - H * 0.012f, cbSmall);
        cbSmall.setTextAlign(Paint.Align.RIGHT);
        cbSmall.setTextSize(H * 0.034f);
        cbSmall.setColor(accentCol);
        cbSmall.setAlpha((int) (200 * e));
        c.drawText("W" + cal.get(java.util.Calendar.WEEK_OF_YEAR),
                padX + leftW, mBase - H * 0.012f, cbSmall);

        // ── 星期表头 ──
        String[] wk = {"一", "二", "三", "四", "五", "六", "日"};
        float cellW = leftW / 7f;
        float headY = padY + H * 0.285f;
        cbSmall.setTextAlign(Paint.Align.CENTER);
        cbSmall.setTypeface(pixel ? Typeface.MONOSPACE : Typeface.DEFAULT);
        cbSmall.setTextSize(H * 0.042f);
        for (int i = 0; i < 7; i++) {
            cbSmall.setColor(i >= 5 ? accentCol : subCol);
            cbSmall.setAlpha((int) ((i >= 5 ? 190 : 130) * e));
            c.drawText(wk[i], padX + cellW * (i + 0.5f), headY, cbSmall);
        }

        // ── 日期网格 ──
        java.util.Calendar first = (java.util.Calendar) cal.clone();
        first.set(java.util.Calendar.DAY_OF_MONTH, 1);
        int offset = (first.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7;
        int days = cal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH);
        int rows = Math.max(5, (offset + days + 6) / 7);
        float gridTop = padY + H * 0.315f;
        float gridBottom = H - padY * 0.55f;
        float rowH = (gridBottom - gridTop) / rows;
        int today = cal.get(java.util.Calendar.DAY_OF_MONTH);
        int[] ev = {4, 12, 18};

        // 网格线
        if (blue || pixel) {
            cbPaint.setStyle(Paint.Style.STROKE);
            cbPaint.setStrokeWidth(Math.max(1f, 0.7f * d));
            cbPaint.setColor(blue ? 0xFFE3EBF4 : 0x5522355A);
            for (int i = 0; i <= 7; i++) {
                float x = padX + cellW * i;
                c.drawLine(x, gridTop, x, gridBottom, cbPaint);
            }
            cbPaint.setColor(blue ? 0xFFE3EBF4 : 0x3322355A);
            for (int i = 0; i <= rows; i++) {
                float y = gridTop + rowH * i;
                c.drawLine(padX, y, padX + leftW, y, cbPaint);
            }
        } else if (ink || candy) {
            cbPaint.setStyle(Paint.Style.STROKE);
            cbPaint.setStrokeWidth(Math.max(1f, 0.6f * d));
            cbPaint.setColor(ink ? 0x22E9E6E2 : 0x12E84A7A);
            for (int i = 1; i <= rows; i++) {
                float y = gridTop + rowH * i;
                c.drawLine(padX, y, padX + leftW, y, cbPaint);
            }
        }

        for (int dd = 1; dd <= days; dd++) {
            int idx = offset + dd - 1;
            int rr = idx / 7, col = idx % 7;
            float cx = padX + cellW * (col + 0.5f);
            float cy = gridTop + rowH * (rr + 0.5f);
            float ap = cbEase((p - 0.08f - idx * 0.012f) / 0.52f);
            float dy = (1 - ap) * H * 0.022f;
            float fs = Math.min(cellW, rowH) * 0.55f;
            boolean isToday = dd == today;
            boolean hasEvent = false;
            for (int k : ev) if (k == dd) { hasEvent = true; break; }
            // 节日当天：数字换成节日色，日期下方挂节日小图标（今日格子已被实心底块占据，不再叠加）
            int fi = cbFestIconAt(cal.get(java.util.Calendar.MONTH) + 1, dd);
            int[] fc = fi != 0 ? cbFestCols(fi, pixel, blue, candy) : null;

            float pop = cbOvershoot((p - 0.55f) / 0.28f);
            if (isToday && pop > 0.05f) {
                float bw = cellW * 0.86f, bh = rowH * 0.72f;
                float l = cx - bw / 2f, t = cy + dy - bh / 2f, r = cx + bw / 2f, b = cy + dy + bh / 2f;
                c.save();
                c.scale(pop, pop, cx, cy + dy);
                if (ink) {
                    cbRect(c, l + 2 * d, t + 2 * d, r + 2 * d, b + 2 * d, 0xFF060606, 255);
                    cbRect(c, l, t, r, b, accentCol, 255);
                } else if (blue) {
                    cbPaint.setStyle(Paint.Style.FILL);
                    cbPaint.setColor(0xFF2457F5);
                    cbPaint.setAlpha(255);
                    c.drawRoundRect(l, t, r, b, 2 * d, 2 * d, cbPaint);
                } else if (pixel) {
                    android.graphics.Path cut = new android.graphics.Path();
                    cut.moveTo(l + 2 * d, t);
                    cut.lineTo(r, t);
                    cut.lineTo(r, b - 2 * d);
                    cut.lineTo(r - 2 * d, b);
                    cut.lineTo(l, b);
                    cut.lineTo(l, t + 2 * d);
                    cut.close();
                    cbPaint.setStyle(Paint.Style.FILL);
                    cbPaint.setColor(0xFF35E1C8);
                    cbPaint.setAlpha(255);
                    c.drawPath(cut, cbPaint);
                } else {
                    cbPaint.setStyle(Paint.Style.FILL);
                    cbPaint.setColor(0xFFFFD77E);
                    cbPaint.setAlpha(255);
                    c.drawRoundRect(l, t, r, b, 5 * d, 5 * d, cbPaint);
                }
                cbSmall.setTextAlign(Paint.Align.CENTER);
                cbSmall.setTextSize(fs);
                cbSmall.setColor(ink ? 0xFF060606 : (pixel ? 0xFF061018 : 0xFFFFFFFF));
                cbSmall.setAlpha(255);
                c.drawText(String.valueOf(dd), cx, cy + dy + fs * 0.35f, cbSmall);
                c.restore();
            } else {
                cbSmall.setTextAlign(Paint.Align.CENTER);
                cbSmall.setTextSize(fs);
                cbSmall.setColor(fi != 0 ? fc[0] : (col >= 5 ? accentCol : inkCol));
                cbSmall.setAlpha((int) ((fi != 0 ? 255 : (col >= 5 ? 235 : 215)) * ap));
                c.drawText(String.valueOf(dd), cx, cy + dy + fs * 0.35f, cbSmall);
            }
            if (fi != 0 && !isToday && ap > 0.05f) {
                float is = Math.min(cellW, rowH) * 0.34f;
                drawCbFestIcon(c, cx, cy + dy + rowH * 0.33f, is, fi, fc[0], fc[1], pixel, (int) (235 * ap));
            } else if (hasEvent && !isToday) {
                cbPaint.setStyle(Paint.Style.FILL);
                cbPaint.setColor(accentCol);
                cbPaint.setAlpha((int) (210 * ap));
                c.drawCircle(cx, cy + dy + rowH * 0.28f, 1.5f * d, cbPaint);
            }
        }

        // ── 右侧天气卡 ──
        float panelW = panelR - panelL;
        float cp = cbEase((p - 0.10f) / 0.55f);
        float shift = (1 - cp) * W * 0.015f;
        float contentX = panelL + panelW * 0.50f + shift;
        float cityX = panelL + panelW * 0.045f;
        float contentR = panelR - panelW * 0.035f;

        if (ink) {
            cbRect(c, panelL - 1 * d, panelT, W, H, 0xFFE0006E, 255);
        } else if (candy) {
            float cr = H * 0.105f;
            cbPaint.setStyle(Paint.Style.FILL);
            cbPaint.setColor(0x22E84A7A);
            cbPaint.setAlpha(255);
            c.drawRoundRect(panelL + 2 * d, panelT + 3 * d, panelR + 2 * d, panelB + 3 * d, cr, cr, cbPaint);
            cbPaint.setColor(0xFFFFFFFF);
            c.drawRoundRect(panelL, panelT, panelR, panelB, cr, cr, cbPaint);
            cbPaint.setStyle(Paint.Style.STROKE);
            cbPaint.setStrokeWidth(1.2f * d);
            cbPaint.setColor(0x33E84A7A);
            c.drawRoundRect(panelL, panelT, panelR, panelB, cr, cr, cbPaint);
            // 糖纸扫光
            c.save();
            c.clipRect(panelL, panelT, panelR, panelB);
            float sx = panelL - panelW + panelW * 2.2f * cbPhase;
            c.rotate(-18f, panelL + panelW / 2f, panelT + (panelB - panelT) / 2f);
            cbPaint.setStyle(Paint.Style.FILL);
            cbPaint.setColor(0x22FFFFFF);
            c.drawRect(sx, panelT - H * 0.1f, sx + panelW * 0.18f, panelB + H * 0.1f, cbPaint);
            c.restore();
        } else if (pixel) {
            cbPaint.setStyle(Paint.Style.FILL);
            cbPaint.setColor(0xFF0B1220);
            cbPaint.setAlpha(255);
            c.drawRect(panelL, panelT, panelR, panelB, cbPaint);
            cbPaint.setStyle(Paint.Style.STROKE);
            cbPaint.setStrokeWidth(Math.max(1f, 0.9f * d));
            cbPaint.setColor(0xFF22355A);
            c.drawRect(panelL, panelT, panelR, panelB, cbPaint);
            float sy = panelT + (panelB - panelT) * cbPhase;
            cbPaint.setStyle(Paint.Style.FILL);
            cbPaint.setColor(0x5535E1C8);
            c.drawRect(panelL, sy, panelR, sy + 1.2f * d, cbPaint);
        } else if (blue) {
            cbPaint.setStyle(Paint.Style.STROKE);
            cbPaint.setStrokeWidth(Math.max(1f, 0.8f * d));
            cbPaint.setColor(0xFFC3D3E6);
            c.drawLine(panelL - W * 0.008f, panelT, panelL - W * 0.008f, panelB, cbPaint);
        }

        // ── 面板内天气特效 + 节日图标掉落（全部裁在面板矩形里，不出面板）──
        int festActive = cbFestActive(cal);
        drawCbWxEffect(c, panelL, panelT, panelR, panelB, candy, pixel, blue, ink,
                cp, festActive, cbFallTypes(festActive));

        // 城市 + 编号
        cbSmall.setTextAlign(Paint.Align.LEFT);
        cbSmall.setTypeface(candy ? Typeface.DEFAULT_BOLD : (pixel ? Typeface.MONOSPACE : Typeface.DEFAULT));
        cbSmall.setTextSize(H * 0.038f);
        cbSmall.setColor(ink ? 0xFF060606 : (candy ? candySub : (pixel ? 0xFF7FE7D9 : (blue ? 0xFF5B7089 : 0xFFFFFFFF))));
        cbSmall.setAlpha((int) (220 * cp));
        c.drawText(cbCity.isEmpty() ? "当前位置" : cbCity, cityX, panelT + H * 0.060f, cbSmall);
        cbSmall.setTextAlign(Paint.Align.RIGHT);
        cbSmall.setTextSize(H * 0.030f);
        cbSmall.setColor(ink ? 0x99060606 : accentCol);
        cbSmall.setAlpha((int) (180 * cp));
        c.drawText(String.format(java.util.Locale.US, "WX-%02d", cbIcon + 1),
                contentR, panelT + H * 0.060f, cbSmall);

        // 节日标签：面板右上角胶囊，非节日日不画
        if (festActive != 0 && cp > 0.02f) {
            String fn = cbFestName(festActive, cal);
            cbSmall.setTypeface(pixel ? Typeface.MONOSPACE : Typeface.DEFAULT);
            cbSmall.setTextSize(H * 0.030f);
            float tw = cbSmall.measureText(fn);
            float px = contentR - tw - 7 * d, py = panelT + H * 0.140f;
            float pl = px - 7 * d, pr = contentR + 7 * d;
            float pt = py - H * 0.036f, pb = py + H * 0.014f;
            int pillCol = candy ? 0xFFFFD3E0 : (pixel ? 0x26FF2E9E : (blue ? 0x3A3D6EA8 : accentCol));
            cbPaint.setStyle(Paint.Style.FILL);
            cbPaint.setColor(pillCol);
            // setAlpha 会覆盖颜色自带的透明度，需把色值 alpha 折算进进度
            cbPaint.setAlpha((int) (cp * ((pillCol >>> 24) & 0xFF)));
            c.drawRoundRect(pl, pt, pr, pb, (pb - pt) / 2f, (pb - pt) / 2f, cbPaint);
            if (pixel) {
                cbPaint.setStyle(Paint.Style.STROKE);
                cbPaint.setStrokeWidth(Math.max(1f, 0.9f * d));
                cbPaint.setColor(0xFFFF2E9E);
                cbPaint.setAlpha((int) (220 * cp));
                c.drawRect(pl, pt, pr, pb, cbPaint);
            }
            cbSmall.setTextAlign(Paint.Align.LEFT);
            cbSmall.setColor(candy ? 0xFFC9506F : (pixel ? 0xFFFF8CC8 : (blue ? 0xFF3D6EA8 : 0xFFFFFFFF)));
            cbSmall.setAlpha((int) (255 * cp));
            c.drawText(fn, px, py, cbSmall);
        }

        // 天气图标（带呼吸/旋转/扫描等）；糖果皮肤由琉璃球承担这个位置，不再画图标
        float iconR = H * 0.125f;
        float iconCx = contentX;
        float iconCy = panelT + H * 0.170f;
        float iconBob = (float) Math.sin(cbPhase * Math.PI * 2) * H * 0.005f;
        float ip = cbEase((p - 0.16f) / 0.52f);
        if (ip > 0.01f && !candy) drawCbWeatherIcon(c, iconCx, iconCy + iconBob, iconR, ip, cbPhase);

        // 温度；糖果皮肤温度落在琉璃球球心
        float tp = cbEase((p - 0.16f) / 0.52f);
        float ty = (candy ? panelT + H * 0.385f : panelT + H * 0.555f) + (1 - tp) * H * 0.045f;
        cbBig.setTypeface(candy ? Typeface.DEFAULT_BOLD : (pixel ? Typeface.MONOSPACE : Typeface.DEFAULT));
        cbBig.setTextAlign(Paint.Align.CENTER);
        cbBig.setTextSize(candy ? H * 0.215f : H * 0.245f);
        cbBig.setColor(candy ? candyInk : (pixel ? 0xFFE6F1FF : (blue ? 0xFF12233B : 0xFF060606)));
        cbBig.setAlpha((int) (255 * tp));
        c.drawText(cbTemp.isEmpty() ? "--" : cbTemp, contentX, ty, cbBig);

        // 天气状况
        float cP = cbEase((p - 0.26f) / 0.48f);
        cbSmall.setTextAlign(Paint.Align.CENTER);
        cbSmall.setTypeface(pixel ? Typeface.MONOSPACE : Typeface.DEFAULT);
        cbSmall.setTextSize(H * 0.048f);
        cbSmall.setColor(candy ? 0xFFB04A6E : (pixel ? 0xFF35E1C8 : (ink ? 0xFF060606 : 0xFF12233B)));
        cbSmall.setAlpha((int) (235 * cP));
        String condText = pixel ? cbCondEn(cbCond) : cbCond;
        c.drawText(condText.isEmpty() ? "—" : condText, contentX, panelT + H * 0.685f, cbSmall);

        // 湿度 / 风
        float mp = cbEase((p - 0.34f) / 0.46f);
        cbSmall.setTextSize(H * 0.036f);
        cbSmall.setColor(candy ? candySub : (pixel ? 0xFF6E86A6 : (ink ? 0x99060606 : 0xFF5B7089)));
        cbSmall.setAlpha((int) (225 * mp));
        String hum = cbHum.isEmpty() ? "--" : cbHum;
        String wnd = cbWind.isEmpty() ? "--" : cbWind;
        String hLab = pixel ? "HUM " + hum : "湿度 " + hum;
        String wLab = pixel ? "WIND " + wnd : "风 " + wnd;
        float metaY = panelT + H * 0.810f;
        float mIcon = H * 0.036f;
        float hw = cbSmall.measureText(hLab);
        float ww = cbSmall.measureText(wLab);
        float gapSmall = H * 0.010f;
        float gapBig = panelW * 0.030f;
        float totalW = mIcon + gapSmall + hw + gapBig + mIcon + gapSmall + ww;
        float startX = contentX - totalW / 2f;
        drawCbDrop(c, startX, metaY - mIcon * 0.65f, mIcon, cbSmall.getColor(), (int) (225 * mp));
        cbSmall.setTextAlign(Paint.Align.LEFT);
        c.drawText(hLab, startX + mIcon + gapSmall, metaY, cbSmall);
        float windIconX = startX + mIcon + gapSmall + hw + gapBig;
        drawCbWind(c, windIconX, metaY - mIcon * 0.60f, mIcon, cbSmall.getColor(), (int) (225 * mp));
        c.drawText(wLab, windIconX + mIcon + gapSmall, metaY, cbSmall);
    }

    private String cbCondEn(String s) {
        if (s == null) return "";
        if (s.contains("晴")) return s.contains("间") ? "PARTLY CLOUDY" : "CLEAR";
        if (s.contains("阴")) return "OVERCAST";
        if (s.contains("雨")) return "RAIN";
        if (s.contains("雪")) return "SNOW";
        if (s.contains("雾") || s.contains("霾")) return "FOG";
        if (s.contains("雷")) return "STORM";
        if (s.contains("云")) return "CLOUDY";
        return s;
    }

    private void cbRect(Canvas c, float l, float t, float r, float b, int color, int alpha) {
        cbPaint.setStyle(Paint.Style.FILL);
        cbPaint.setPathEffect(null);
        cbPaint.setColor(color);
        cbPaint.setAlpha(alpha);
        c.drawRect(l, t, r, b, cbPaint);
    }

    private void drawCbDrop(Canvas c, float x, float y, float s, int color, int alpha) {
        android.graphics.Path p = new android.graphics.Path();
        p.moveTo(x + s * 0.5f, y);
        p.cubicTo(x + s * 0.5f, y + s * 0.2f, x + s * 0.12f, y + s * 0.52f, x + s * 0.12f, y + s * 0.72f);
        p.cubicTo(x + s * 0.12f, y + s * 0.96f, x + s * 0.88f, y + s * 0.96f, x + s * 0.88f, y + s * 0.72f);
        p.cubicTo(x + s * 0.88f, y + s * 0.52f, x + s * 0.5f, y + s * 0.2f, x + s * 0.5f, y);
        p.close();
        cbPaint.setStyle(Paint.Style.FILL);
        cbPaint.setColor(color);
        cbPaint.setAlpha(alpha);
        c.drawPath(p, cbPaint);
    }

    private void drawCbWind(Canvas c, float x, float y, float s, int color, int alpha) {
        cbPaint.setStyle(Paint.Style.STROKE);
        cbPaint.setStrokeWidth(Math.max(1f, s * 0.08f));
        cbPaint.setColor(color);
        cbPaint.setAlpha(alpha);
        c.drawLine(x, y + s * 0.18f, x + s * 0.72f, y + s * 0.18f, cbPaint);
        c.drawLine(x + s * 0.18f, y + s * 0.48f, x + s * 0.95f, y + s * 0.48f, cbPaint);
        c.drawLine(x, y + s * 0.78f, x + s * 0.60f, y + s * 0.78f, cbPaint);
    }

    // ══════════════════════════ 节日表 / 节日图标 ══════════════════════════
    // 图标 id
    private static final int F_NONE = 0, F_TREE = 1, F_GIFT = 2, F_STAR = 3, F_HEART = 4, F_BALLOON = 5, F_FLAG = 6;
    /** {月, 日, 连续生效天数, 图标}；按时间顺序，命中即返回 */
    private static final int[][] CB_FEST = {
            {1, 1, 1, F_STAR}, {2, 14, 1, F_HEART}, {5, 1, 1, F_STAR}, {6, 1, 1, F_BALLOON},
            {10, 1, 7, F_FLAG}, {12, 24, 1, F_GIFT}, {12, 25, 1, F_TREE}, {12, 31, 1, F_STAR}};

    /** 今天是否处于某个节日的生效窗口内（含当天），返回图标 id，0 表示平日 */
    private int cbFestActive(java.util.Calendar cal) {
        int m = cal.get(java.util.Calendar.MONTH) + 1, d = cal.get(java.util.Calendar.DAY_OF_MONTH);
        for (int[] f : CB_FEST) {
            if (f[0] != m) continue;
            int off = d - f[1];
            if (off >= 0 && off < f[2]) return f[3];
        }
        return F_NONE;
    }

    /** 日历用：精确到某一天是否节日 */
    private int cbFestIconAt(int m, int d) {
        for (int[] f : CB_FEST) if (f[0] == m && f[1] == d) return f[3];
        return F_NONE;
    }

    /** 掉落层用：当前节日窗口里要混合下落的图标种类 */
    private int[] cbFallTypes(int active) {
        switch (active) {
            case F_GIFT: return new int[]{F_GIFT, F_TREE, F_STAR};
            case F_TREE: return new int[]{F_TREE, F_GIFT, F_STAR};
            case F_STAR: return new int[]{F_STAR};
            case F_HEART: return new int[]{F_HEART, F_STAR};
            case F_BALLOON: return new int[]{F_BALLOON, F_STAR};
            case F_FLAG: return new int[]{F_FLAG, F_STAR};
            default: return new int[0];
        }
    }

    private String cbFestName(int icon, java.util.Calendar cal) {
        int m = cal.get(java.util.Calendar.MONTH) + 1, d = cal.get(java.util.Calendar.DAY_OF_MONTH);
        switch (icon) {
            case F_TREE: return "圣诞节";
            case F_GIFT: return "平安夜";
            case F_HEART: return "情人节";
            case F_BALLOON: return "儿童节";
            case F_FLAG: return "国庆节";
            case F_STAR: return (m == 12 && d == 31) ? "跨年夜" : (m == 1 && d == 1 ? "元旦" : "节日");
            default: return "节日";
        }
    }

    /** 三套皮肤各自的节日配色 {主色, 副色} */
    private int[] cbFestCols(int icon, boolean pixel, boolean blue, boolean candy) {
        if (pixel) {
            switch (icon) {
                case F_TREE: return new int[]{0xFF46F5A8, 0xFF27B37C};
                case F_GIFT: return new int[]{0xFFFF2E9E, 0xFF46F5A8};
                case F_STAR: return new int[]{0xFFFFD24A, 0xFFFFB01F};
                case F_HEART: return new int[]{0xFFFF2E9E, 0xFFFF8CC8};
                case F_BALLOON: return new int[]{0xFF46F5A8, 0xFFE8F7F0};
                case F_FLAG: return new int[]{0xFFFF2E9E, 0xFFFFD24A};
                default: return new int[]{0xFF46F5A8, 0xFF46F5A8};
            }
        }
        if (blue) {
            switch (icon) {
                case F_TREE: return new int[]{0xFF3D6EA8, 0xFF6FA3D6};
                case F_GIFT: return new int[]{0xFF3D6EA8, 0xFFB98A3C};
                case F_STAR: return new int[]{0xFFB98A3C, 0xFFD9B36C};
                case F_HEART: return new int[]{0xFFC2557A, 0xFFE0A0B8};
                case F_BALLOON: return new int[]{0xFF5E9BD6, 0xFF9CC2EA};
                case F_FLAG: return new int[]{0xFFC8102E, 0xFFB98A3C};
                default: return new int[]{0xFF3D6EA8, 0xFF3D6EA8};
            }
        }
        // 糖果 / 其它：糖果色
        switch (icon) {
            case F_TREE: return new int[]{0xFF3FB08F, 0xFF7FD6BC};
            case F_GIFT: return new int[]{0xFFF27395, 0xFFF9B4C6};
            case F_STAR: return new int[]{0xFFF2A03D, 0xFFF8C98A};
            case F_HEART: return new int[]{0xFFF27395, 0xFFF9B4C6};
            case F_BALLOON: return new int[]{0xFF6CC9F2, 0xFFB6E6FA};
            case F_FLAG: return new int[]{0xFFE84A7A, 0xFFF2A03D};
            default: return new int[]{0xFFF27395, 0xFFF9B4C6};
        }
    }

    /** 确定性伪随机：同 i / salt 永远同一个值，掉落布局不随帧抖动 */
    private static float cbH(int i, int salt) {
        int x = (i * 73856093) ^ (salt * 19349663 ^ 0x5BD1E995);
        x = (x ^ (x >>> 13)) * 0x5BD1E995;
        x ^= x >>> 15;
        return (x & 0x7FFFFFFF) / (float) 0x7FFFFFFF;
    }

    /**
     * 画一个节日图标。像素皮肤全部用直角方块并对齐整像素；其它皮肤用路径。
     * (cx, cy) 为图标中心，s 为图标外接尺寸。
     */
    private void drawCbFestIcon(Canvas c, float cx, float cy, float s, int type, int colA, int colB, boolean pixel, int alpha) {
        if (alpha <= 2 || s <= 0) return;
        cbPaint.setStyle(Paint.Style.FILL);
        cbPaint.setPathEffect(null);
        cbPaint.setStrokeWidth(Math.max(1f, s * 0.08f));
        cbPaint.setAlpha(alpha);
        if (pixel) {
            // 整像素对齐
            float u = Math.max(1f, (float) Math.floor(s / 12f));
            cx = (float) Math.round(cx / u) * u;
            cy = (float) Math.round(cy / u) * u;
            s = u * 12f;
        }
        switch (type) {
            case F_TREE: {
                if (pixel) {
                    cbPaint.setColor(colA);
                    c.drawRect(cx - s * 0.12f, cy - s * 0.5f, cx + s * 0.12f, cy - s * 0.30f, cbPaint); // 顶
                    c.drawRect(cx - s * 0.25f, cy - s * 0.30f, cx + s * 0.25f, cy - s * 0.08f, cbPaint);
                    c.drawRect(cx - s * 0.38f, cy - s * 0.08f, cx + s * 0.38f, cy + s * 0.14f, cbPaint);
                    c.drawRect(cx - s * 0.5f, cy + s * 0.14f, cx + s * 0.5f, cy + s * 0.34f, cbPaint);
                    cbPaint.setColor(0xFF9E5B33);
                    c.drawRect(cx - s * 0.10f, cy + s * 0.34f, cx + s * 0.10f, cy + s * 0.5f, cbPaint);
                    cbPaint.setColor(colB);
                    c.drawRect(cx - s * 0.12f, cy - s * 0.08f, cx - s * 0.02f, cy + s * 0.02f, cbPaint); // 彩灯
                    c.drawRect(cx + s * 0.14f, cy + s * 0.14f, cx + s * 0.24f, cy + s * 0.24f, cbPaint);
                } else {
                    android.graphics.Path p = new android.graphics.Path();
                    p.moveTo(cx, cy - s * 0.52f);
                    p.lineTo(cx + s * 0.22f, cy - s * 0.18f); p.lineTo(cx + s * 0.10f, cy - s * 0.18f);
                    p.lineTo(cx + s * 0.36f, cy + s * 0.14f); p.lineTo(cx + s * 0.20f, cy + s * 0.14f);
                    p.lineTo(cx + s * 0.50f, cy + s * 0.46f); p.lineTo(cx - s * 0.50f, cy + s * 0.46f);
                    p.lineTo(cx - s * 0.20f, cy + s * 0.14f); p.lineTo(cx - s * 0.36f, cy + s * 0.14f);
                    p.lineTo(cx - s * 0.10f, cy - s * 0.18f); p.lineTo(cx - s * 0.22f, cy - s * 0.18f);
                    p.close();
                    cbPaint.setColor(colA);
                    c.drawPath(p, cbPaint);
                    cbPaint.setColor(0xFFB4693A);
                    c.drawRect(cx - s * 0.08f, cy + s * 0.46f, cx + s * 0.08f, cy + s * 0.54f, cbPaint);
                    cbPaint.setColor(colB);
                    c.drawCircle(cx - s * 0.16f, cy + s * 0.10f, s * 0.05f, cbPaint);
                    c.drawCircle(cx + s * 0.18f, cy + s * 0.26f, s * 0.05f, cbPaint);
                }
                break;
            }
            case F_GIFT: {
                if (pixel) {
                    cbPaint.setColor(colA);
                    c.drawRect(cx - s * 0.36f, cy - s * 0.24f, cx + s * 0.36f, cy - s * 0.10f, cbPaint); // 盖
                    c.drawRect(cx - s * 0.36f, cy - s * 0.50f, cx - s * 0.02f, cy - s * 0.36f, cbPaint); // 蝴蝶结
                    c.drawRect(cx + s * 0.02f, cy - s * 0.50f, cx + s * 0.36f, cy - s * 0.36f, cbPaint);
                    cbPaint.setColor(colB);
                    c.drawRect(cx - s * 0.30f, cy - s * 0.10f, cx + s * 0.30f, cy + s * 0.50f, cbPaint); // 盒
                    cbPaint.setColor(colA);
                    c.drawRect(cx - s * 0.06f, cy - s * 0.10f, cx + s * 0.06f, cy + s * 0.50f, cbPaint); // 竖带
                } else {
                    cbPaint.setColor(colB);
                    c.drawRoundRect(cx - s * 0.32f, cy - s * 0.12f, cx + s * 0.32f, cy + s * 0.50f, s * 0.08f, s * 0.08f, cbPaint);
                    cbPaint.setColor(colA);
                    c.drawRoundRect(cx - s * 0.38f, cy - s * 0.26f, cx + s * 0.38f, cy - s * 0.06f, s * 0.06f, s * 0.06f, cbPaint);
                    c.drawRect(cx - s * 0.06f, cy - s * 0.26f, cx + s * 0.06f, cy + s * 0.50f, cbPaint);
                    cbPaint.setStyle(Paint.Style.STROKE);
                    cbPaint.setStrokeWidth(Math.max(1f, s * 0.07f));
                    c.drawCircle(cx - s * 0.14f, cy - s * 0.36f, s * 0.12f, cbPaint);
                    c.drawCircle(cx + s * 0.14f, cy - s * 0.36f, s * 0.12f, cbPaint);
                }
                break;
            }
            case F_STAR: {
                android.graphics.Path p = new android.graphics.Path();
                if (pixel) {
                    cbPaint.setColor(colA);
                    c.drawRect(cx - s * 0.12f, cy - s * 0.50f, cx + s * 0.12f, cy + s * 0.50f, cbPaint);
                    c.drawRect(cx - s * 0.50f, cy - s * 0.12f, cx + s * 0.50f, cy + s * 0.12f, cbPaint);
                    cbPaint.setColor(colB);
                    c.drawRect(cx - s * 0.30f, cy - s * 0.30f, cx + s * 0.30f, cy + s * 0.30f, cbPaint);
                    cbPaint.setColor(colA);
                    c.drawRect(cx - s * 0.12f, cy - s * 0.12f, cx + s * 0.12f, cy + s * 0.12f, cbPaint);
                } else {
                    for (int i = 0; i < 10; i++) {
                        double a = -Math.PI / 2 + i * Math.PI / 5;
                        float rr = (i % 2 == 0) ? s * 0.52f : s * 0.22f;
                        float x = cx + (float) Math.cos(a) * rr, y = cy + (float) Math.sin(a) * rr;
                        if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
                    }
                    p.close();
                    cbPaint.setColor(colA);
                    c.drawPath(p, cbPaint);
                }
                break;
            }
            case F_HEART: {
                android.graphics.Path p = new android.graphics.Path();
                p.moveTo(cx, cy + s * 0.48f);
                p.cubicTo(cx - s * 0.60f, cy + s * 0.02f, cx - s * 0.36f, cy - s * 0.52f, cx, cy - s * 0.20f);
                p.cubicTo(cx + s * 0.36f, cy - s * 0.52f, cx + s * 0.60f, cy + s * 0.02f, cx, cy + s * 0.48f);
                p.close();
                cbPaint.setColor(colA);
                c.drawPath(p, cbPaint);
                if (!pixel) {
                    cbPaint.setColor(colB);
                    c.drawCircle(cx - s * 0.20f, cy - s * 0.18f, s * 0.07f, cbPaint);
                }
                break;
            }
            case F_BALLOON: {
                cbPaint.setColor(colA);
                c.drawOval(new android.graphics.RectF(cx - s * 0.34f, cy - s * 0.52f, cx + s * 0.34f, cy + s * 0.22f), cbPaint);
                android.graphics.Path k = new android.graphics.Path();
                k.moveTo(cx - s * 0.08f, cy + s * 0.22f); k.lineTo(cx + s * 0.08f, cy + s * 0.22f); k.lineTo(cx, cy + s * 0.34f); k.close();
                c.drawPath(k, cbPaint);
                cbPaint.setStyle(Paint.Style.STROKE);
                cbPaint.setStrokeWidth(Math.max(1f, s * 0.05f));
                cbPaint.setColor(colB);
                c.drawLine(cx, cy + s * 0.34f, cx + s * 0.10f, cy + s * 0.52f, cbPaint);
                if (!pixel) {
                    cbPaint.setStyle(Paint.Style.FILL);
                    c.drawOval(new android.graphics.RectF(cx - s * 0.22f, cy - s * 0.42f, cx - s * 0.06f, cy - s * 0.22f), cbPaint);
                }
                break;
            }
            case F_FLAG: {
                cbPaint.setStyle(Paint.Style.STROKE);
                cbPaint.setStrokeWidth(Math.max(1f, s * 0.07f));
                cbPaint.setColor(colB);
                c.drawLine(cx - s * 0.30f, cy - s * 0.50f, cx - s * 0.30f, cy + s * 0.52f, cbPaint);
                cbPaint.setStyle(Paint.Style.FILL);
                cbPaint.setColor(colA);
                c.drawRect(cx - s * 0.30f, cy - s * 0.50f, cx + s * 0.48f, cy - s * 0.06f, cbPaint);
                cbPaint.setColor(colB);
                c.drawCircle(cx - s * 0.12f, cy - s * 0.36f, s * 0.07f, cbPaint);
                break;
            }
            default: break;
        }
    }

    /** 节日图标掉落层：只在 [l,t,r,b] 内下落，顶部淡入、底部淡出，循环周期跟随 cbPhase */
    private void drawCbFestFall(Canvas c, float l, float t, float r, float b, boolean pixel, boolean blue, int[] types, float alpha) {
        if (types == null || types.length == 0 || alpha <= 0.01f) return;
        int n = 12;
        float hgt = b - t;
        float wid = r - l;
        for (int i = 0; i < n; i++) {
            float prog = (cbPhase + cbH(i, 11)) % 1f;
            // 从面板表头行（城市 / WX 编号）之下起落，不压表头
            float top = t + hgt * 0.17f;
            float y = top - hgt * 0.05f + prog * (hgt * 0.94f + hgt * 0.05f);
            // 右侧天气区横向铺满，略避开中间温度大字；非像素皮肤带轻微左右摆动，像飘落
            float x = l + wid * (0.08f + 0.84f * cbH(i, 23));
            if (!pixel) x += (float) Math.sin(prog * Math.PI * 2f + i * 1.7f) * wid * 0.035f;
            float s = Math.min(wid, hgt) * (pixel ? (0.05f + 0.055f * cbH(i, 37)) : (0.06f + 0.07f * cbH(i, 37)));
            float fade = cbEase(Math.min(1f, prog / 0.10f)) * (1f - cbEase(Math.max(0f, (prog - 0.74f) / 0.22f)));
            if (fade <= 0.01f) continue;
            int type = types[i % types.length];
            int[] cols = cbFestCols(type, pixel, blue, !pixel && !blue);
            int a = (int) (alpha * fade * 225);
            // 光带拖尾：三段渐隐，不用 Shader，避免每帧分配
            if (!pixel) {
                cbPaint.setColor(cols[0]);
                for (int k = 1; k <= 3; k++) {
                    cbPaint.setAlpha((int) (a * (0.26f / k)));
                    float tx = x + (k - 2) * s * 0.04f;
                    c.drawRect(tx - s * 0.03f, y - s * (0.6f + k * 0.55f), tx + s * 0.03f, y - s * 0.6f, cbPaint);
                }
            } else {
                cbPaint.setColor(cols[0]);
                cbPaint.setAlpha((int) (a * 0.45f));
                c.drawRect(x - s * 0.04f, y - s * 1.2f, x + s * 0.04f, y - s * 0.6f, cbPaint);
            }
            drawCbFestIcon(c, x, y, s, type, cols[0], cols[1], pixel, a);
        }
    }

    /**
     * 面板内天气特效层。平时只画天气粒子，节日窗口里在天气粒子中夹带节日图标下落。
     * 糖果 → 雪境琉璃球；像素 → 霓虹雨巷；专业 → 极光琉璃。全部裁切在面板内。
     */
    private void drawCbWxEffect(Canvas c, float l, float t, float r, float b, boolean candy, boolean pixel, boolean blue,
                                boolean ink, float alpha, int festActive, int[] fallTypes) {
        if (alpha <= 0.01f) return;
        float d = dens;
        float pw = r - l, ph = b - t;
        // 天气类型：0 晴 / 1 雨 / 2 雪 / 3 阴或多云
        String cond = cbCond == null ? "" : cbCond;
        int wx = cond.contains("雪") ? 2 : (cond.contains("雨") ? 1 : (cond.contains("晴") ? 0 : 3));

        c.save();
        if (candy) {
            // 圆角裁切与面板一致
            float cr = ph * 0.12f;
            android.graphics.Path clip = new android.graphics.Path();
            clip.addRoundRect(new android.graphics.RectF(l, t, r, b), cr, cr, android.graphics.Path.Direction.CW);
            c.clipPath(clip);
        } else {
            c.clipRect(l, t, r, b);
        }

        if (candy) {
            // ── 雪境琉璃球：球体渐变 + 球内天气粒子 ──
            float orbR = Math.min(pw * 0.42f, ph * 0.30f);
            float cx = l + pw * 0.5f, cy = t + ph * 0.33f;
            cbPaint.setStyle(Paint.Style.FILL);
            cbPaint.setAlpha((int) (255 * alpha));
            cbPaint.setShader(new android.graphics.RadialGradient(
                    cx - orbR * 0.3f, cy - orbR * 0.35f, orbR * 1.15f,
                    new int[]{0xFFFFFFFF, 0xFFFFE7F0, 0xFFFFC6DA, 0xFFF0A2C0},
                    new float[]{0f, 0.45f, 0.78f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, orbR, cbPaint);
            cbPaint.setShader(null);
            // 球面高光
            cbPaint.setColor(0x66FFFFFF);
            c.drawOval(new android.graphics.RectF(cx - orbR * 0.55f, cy - orbR * 0.72f, cx - orbR * 0.05f, cy - orbR * 0.42f), cbPaint);
            // 玻璃边
            cbPaint.setStyle(Paint.Style.STROKE);
            cbPaint.setStrokeWidth(Math.max(1f, 1.2f * d));
            cbPaint.setColor(0xCCFFFFFF);
            c.drawCircle(cx, cy, orbR, cbPaint);
            cbPaint.setStyle(Paint.Style.FILL);

            // 球内粒子（裁在球里）
            c.save();
            c.clipPath(circlePath(cx, cy, orbR * 0.96f));
            drawCbParticles(c, cx - orbR, cy - orbR, cx + orbR, cy + orbR, wx, false, alpha, 34);
            // 球底积雪
            cbPaint.setColor(0xE6FFFFFF);
            c.drawOval(new android.graphics.RectF(cx - orbR * 0.9f, cy + orbR * 0.62f, cx + orbR * 0.9f, cy + orbR * 1.15f), cbPaint);
            c.restore();

            // 球外（面板内）节日掉落；下边界收到天气状况文字之上，不压字
            drawCbFestFall(c, l, t, r, t + ph * 0.62f, false, false, fallTypes, alpha);
        } else if (pixel) {
            // ── 霓虹雨巷：贴网格的竖直像素雨柱（横坐标对齐网格、无抗锯齿，纵向平滑）+ 地面透视网格 ──
            float groundY = t + ph * 0.70f;
            float u = Math.max(2f, (float) Math.floor(1.1f * d));   // 像素网格单元
            cbPaint.setAntiAlias(false);
            cbPaint.setStyle(Paint.Style.FILL);
            c.save();
            c.clipRect(l, t, r, groundY);   // 雨只落到地平线，不穿过地面网格
            // 远层雨（1u 宽、短、暗）
            for (int i = 0; i < 30; i++) {
                float x = l + pw * cbH(i, 101);
                x = (float) Math.floor(x / u) * u;
                float prog = (cbPhase * 1.15f + cbH(i, 103)) % 1f;
                float len = u * (5f + 6f * cbH(i, 107));
                float y = t - len + prog * (groundY - t + len * 2f);
                boolean mag = cbH(i, 109) < 0.3f;
                cbPaint.setColor(mag ? 0x73FF2E9E : 0x7346F5A8);
                c.drawRect(x, y, x + u, y + len, cbPaint);
            }
            // 近层雨（2u 宽、长、亮，顶部留 1u 暗头做速度感）
            for (int i = 0; i < 12; i++) {
                float x = l + pw * cbH(i, 113);
                x = (float) Math.floor(x / u) * u;
                float prog = (cbPhase * 1.7f + cbH(i, 127)) % 1f;
                float len = u * (10f + 10f * cbH(i, 131));
                float y = t - len + prog * (groundY - t + len * 2f);
                boolean mag = cbH(i, 137) < 0.3f;
                cbPaint.setColor(mag ? 0xCCFF2E9E : 0xCC46F5A8);
                c.drawRect(x, y + u, x + u * 2f, y + len, cbPaint);
                cbPaint.setColor(mag ? 0x59FF2E9E : 0x5946F5A8);
                c.drawRect(x, y, x + u * 2f, y + u, cbPaint);
            }
            c.restore();
            cbPaint.setAntiAlias(true);
            // 地平线（贴网格）
            groundY = (float) Math.floor(groundY / u) * u;
            cbPaint.setColor(0xCC46F5A8);
            c.drawRect(l, groundY - u * 0.5f, r, groundY + u * 0.5f, cbPaint);
            // 地面：横线间距递增 + 纵向扇形
            cbPaint.setStyle(Paint.Style.STROKE);
            cbPaint.setColor(0x5546F5A8);
            cbPaint.setStrokeWidth(Math.max(1f, 0.8f * d));
            float gy = groundY;
            float step = ph * 0.012f;
            int row = 0;
            while (gy < b && row < 12) {
                c.drawLine(l, gy, r, gy, cbPaint);
                gy += step; step *= 1.28f; row++;
            }
            for (int i = 0; i <= 8; i++) {
                float xb = l + pw * i / 8f;
                float xt = l + pw * (0.5f + (i / 8f - 0.5f) * 0.55f);
                c.drawLine(xt, groundY, xb, b, cbPaint);
            }
            // 节日掉落（像素风，落在地面之上，但不压天气状况文字）
            drawCbFestFall(c, l, t, r, Math.min(groundY, t + ph * 0.62f), true, false, fallTypes, alpha);
        } else if (blue) {
            // ── 极光琉璃：三条模糊光带横贯面板上部 + 星尘 ──
            float skyB = t + ph * 0.46f;
            c.save();
            c.clipRect(l, t, r, skyB);
            for (int i = 0; i < 3; i++) {
                float bw = pw * (1.1f + i * 0.15f);
                float bh = ph * (0.09f + i * 0.035f);
                float bx = l + pw * 0.5f - bw / 2f;
                float by = t + ph * (0.08f + i * 0.085f);
                cbBlur.setShader(new android.graphics.LinearGradient(bx, by, bx + bw, by,
                        new int[]{0x0000, i == 1 ? 0x9960CEFF : (i == 2 ? 0x8C7C8CF5 : 0xB378D7FF),
                                i == 2 ? 0x80C496FF : 0x80788CF5, 0x0000},
                        new float[]{0f, 0.30f, 0.68f, 1f}, android.graphics.Shader.TileMode.CLAMP));
                cbBlur.setAlpha((int) (alpha * 255));
                c.save();
                c.rotate(-8f - i * 1.5f, l + pw * 0.5f, by);
                c.drawRoundRect(bx, by - bh / 2f, bx + bw, by + bh / 2f, bh / 2f, bh / 2f, cbBlur);
                c.restore();
            }
            cbBlur.setShader(null);
            // 极光细纹
            cbPaint.setStyle(Paint.Style.STROKE);
            cbPaint.setStrokeWidth(Math.max(1f, 0.8f * d));
            cbPaint.setColor(0x33FFFFFF);
            c.save();
            c.rotate(-8f, l + pw * 0.5f, t + ph * 0.2f);
            for (int i = 0; i < 14; i++) {
                float x = l - pw * 0.1f + i * pw * 0.09f;
                c.drawLine(x, t - ph * 0.05f, x, t + ph * 0.30f, cbPaint);
            }
            c.restore();
            c.restore();
            // 星尘
            for (int i = 0; i < 18; i++) {
                float x = l + pw * cbH(i, 211);
                float y = t + skyB * 0.95f * cbH(i, 223);
                float tw = 0.5f + 0.5f * (float) Math.sin(cbPhase * Math.PI * 2 + i);
                cbPaint.setStyle(Paint.Style.FILL);
                cbPaint.setColor(0xFF8FC4EE);
                cbPaint.setAlpha((int) (alpha * (90 + 120 * tw)));
                c.drawCircle(x, y, Math.max(0.8f, 0.9f * d), cbPaint);
            }
            cbPaint.setAlpha((int) (alpha * 255));
            // 节日掉落
            drawCbFestFall(c, l, t, r, t + ph * 0.62f, false, true, fallTypes, alpha);
        } else {
            // 墨色皮肤：只做节日掉落，不加天气层
            drawCbFestFall(c, l, t, r, t + ph * 0.62f, false, false, fallTypes, alpha);
        }
        c.restore();
    }

    private android.graphics.Path circlePath(float cx, float cy, float r) {
        android.graphics.Path p = new android.graphics.Path();
        p.addCircle(cx, cy, r, android.graphics.Path.Direction.CW);
        return p;
    }

    /** 通用天气粒子：雪 → 飘雪；雨 → 雨滴；晴 → 闪烁星点；阴/多云 → 慢速浮尘 */
    private void drawCbParticles(Canvas c, float l, float t, float r, float b, int wx, boolean pixel, float alpha, int n) {
        float d = dens;
        float w = r - l, h = b - t;
        for (int i = 0; i < n; i++) {
            float speed = 0.35f + 0.65f * cbH(i, 301);
            float prog = (cbPhase * speed + cbH(i, 307)) % 1f;
            float y = t + prog * h;
            float x = l + w * cbH(i, 311);
            cbPaint.setStyle(Paint.Style.FILL);
            switch (wx) {
                case 2: { // 雪：带横向摆动
                    float sway = (float) Math.sin(cbPhase * Math.PI * 2f * speed + i) * w * 0.03f;
                    float sz = Math.max(1f, (0.8f + 1.4f * cbH(i, 313)) * d);
                    cbPaint.setColor(0xFFFFFFFF);
                    cbPaint.setAlpha((int) (alpha * (150 + 90 * cbH(i, 317))));
                    c.drawCircle(x + sway, y, sz, cbPaint);
                    break;
                }
                case 1: { // 雨
                    float len = h * (0.05f + 0.06f * cbH(i, 313));
                    cbPaint.setStyle(Paint.Style.STROKE);
                    cbPaint.setStrokeWidth(Math.max(1f, 0.9f * d));
                    cbPaint.setColor(0xCCFFFFFF);
                    cbPaint.setAlpha((int) (alpha * 200));
                    c.drawLine(x, y, x + w * 0.01f, y + len, cbPaint);
                    break;
                }
                case 0: { // 晴：闪烁
                    float tw = 0.5f + 0.5f * (float) Math.sin(cbPhase * Math.PI * 2f * (1f + speed) + i * 1.7f);
                    cbPaint.setColor(0xFFFFFFFF);
                    cbPaint.setAlpha((int) (alpha * (60 + 170 * tw)));
                    float sz = Math.max(1f, (0.9f + 1.1f * cbH(i, 313)) * d);
                    if (pixel) c.drawRect(x - sz, y - sz, x + sz, y + sz, cbPaint);
                    else c.drawCircle(x, y, sz, cbPaint);
                    break;
                }
                default: { // 阴 / 多云：浮尘
                    cbPaint.setColor(0xCCFFFFFF);
                    cbPaint.setAlpha((int) (alpha * (90 + 70 * cbH(i, 317))));
                    c.drawCircle(x, y, Math.max(0.8f, 0.9f * d), cbPaint);
                    break;
                }
            }
        }
    }

    private void drawCbWeatherIcon(Canvas c, float cx, float cy, float r, float alpha, float phase) {
        if (alpha <= 0.01f) return;
        boolean ink = !lightSkin && !pixelSkin && !candySkin;
        boolean pixel = pixelSkin;
        boolean candy = candySkin;
        int a = (int) (255 * alpha);
        boolean showSun = cbIcon != Weather.WX_OVERCAST && cbIcon != Weather.WX_FOG;
        boolean showCloud = cbIcon != Weather.WX_SUN;
        if (lightSkin || candySkin) {
            // 蓝图（默认钴蓝秩序也走这一套）：虚线定位圈 + 蓝线太阳 + 白描云
            cbPaint.setStyle(Paint.Style.STROKE);
            cbPaint.setStrokeWidth(Math.max(1f, 0.8f * dens));
            cbPaint.setColor(0xAA2457F5);
            cbPaint.setAlpha((int) (alpha * 130));
            cbPaint.setPathEffect(new android.graphics.DashPathEffect(new float[]{2.2f * dens, 3.2f * dens}, 0));
            c.drawCircle(cx, cy + r * 0.12f, r * 1.03f, cbPaint);
            cbPaint.setPathEffect(null);
            float sunX = cx + r * 0.20f, sunY = cy - r * 0.30f, sr = r * 0.35f;
            if (showSun) {
                cbPaint.setStyle(Paint.Style.FILL);
                cbPaint.setColor(0xFFE9F1FB);
                cbPaint.setAlpha(a);
                c.drawCircle(sunX, sunY, sr, cbPaint);
                cbPaint.setStyle(Paint.Style.STROKE);
                cbPaint.setStrokeWidth(Math.max(1f, 0.85f * dens));
                cbPaint.setColor(0xFF12233B);
                c.drawCircle(sunX, sunY, sr, cbPaint);
                c.save();
                c.rotate(phase * 38f, sunX, sunY);
                cbPaint.setStrokeWidth(Math.max(1f, 0.7f * dens));
                cbPaint.setColor(0xFF2457F5);
                for (int i = 0; i < 12; i++) {
                    float ang = (float) (i * Math.PI / 6);
                    float x1 = sunX + (float) Math.cos(ang) * sr * 1.28f;
                    float y1 = sunY + (float) Math.sin(ang) * sr * 1.28f;
                    float x2 = sunX + (float) Math.cos(ang) * sr * 1.62f;
                    float y2 = sunY + (float) Math.sin(ang) * sr * 1.62f;
                    c.drawLine(x1, y1, x2, y2, cbPaint);
                }
                c.restore();
            }
            if (showCloud) {
                drawCbCloud(c, cx, cy + r * 0.13f, r * 1.62f, r * 0.80f, 0xFFFCFDFF, 0xFF12233B, 1.2f * dens, a);
                cbPaint.setStyle(Paint.Style.STROKE);
                cbPaint.setStrokeWidth(Math.max(1f, 0.7f * dens));
                cbPaint.setColor(0x882457F5);
                c.drawLine(cx - r * 0.70f, cy + r * 0.80f, cx - r * 0.26f, cy + r * 0.80f, cbPaint);
            }
        } else if (pixel) {
            cbPaint.setAntiAlias(false);
            float sunX = cx + r * 0.22f, sunY = cy - r * 0.32f, ss = r * 0.36f;
            if (showSun) {
                cbPaint.setStyle(Paint.Style.FILL);
                cbPaint.setColor(0xFFFF3D8A);
                cbPaint.setAlpha(a);
                c.drawRect(sunX - ss / 2f, sunY - ss / 2f, sunX + ss / 2f, sunY + ss / 2f, cbPaint);
                cbPaint.setColor(0xFFFF9DB8);
                c.drawRect(sunX - ss * 0.16f, sunY - ss * 0.16f, sunX + ss * 0.16f, sunY + ss * 0.16f, cbPaint);
                cbPaint.setColor(0xFFFF3D8A);
                float u = ss * 0.30f;
                c.drawRect(sunX - u / 2f, sunY - ss * 0.88f, sunX + u / 2f, sunY - ss * 0.55f, cbPaint);
                c.drawRect(sunX - u / 2f, sunY + ss * 0.55f, sunX + u / 2f, sunY + ss * 0.88f, cbPaint);
                c.drawRect(sunX - ss * 0.88f, sunY - u / 2f, sunX - ss * 0.55f, sunY + u / 2f, cbPaint);
                c.drawRect(sunX + ss * 0.55f, sunY - u / 2f, sunX + ss * 0.88f, sunY + u / 2f, cbPaint);
            }
            if (showCloud) {
                drawCbCloud(c, cx, cy + r * 0.14f, r * 1.62f, r * 0.82f, 0xFFE6F1FF, 0xFF35E1C8, 1.4f * dens, a);
            }
            cbPaint.setAntiAlias(true);
        } else if (candy) {
            // 糖果：渐变糖太阳 + 粉边奶油云 + 闪星
            float sunX = cx + r * 0.18f, sunY = cy - r * 0.32f, sr = r * 0.36f;
            if (showSun) {
                cbPaint.setStyle(Paint.Style.FILL);
                cbPaint.setShader(new android.graphics.RadialGradient(sunX - sr * 0.25f, sunY - sr * 0.25f, sr * 1.4f,
                        new int[]{0xFFFFF8DA, 0xFFFFD77E}, null, android.graphics.Shader.TileMode.CLAMP));
                cbPaint.setAlpha(a);
                c.drawCircle(sunX, sunY, sr, cbPaint);
                cbPaint.setShader(null);
                cbPaint.setStyle(Paint.Style.STROKE);
                cbPaint.setStrokeWidth(Math.max(1f, 0.8f * dens));
                cbPaint.setColor(0xFFE8A94E);
                cbPaint.setAlpha(a);
                c.drawCircle(sunX, sunY, sr, cbPaint);
                cbPaint.setColor(0xFFF2B95C);
                for (int i = 0; i < 8; i++) {
                    float ang = (float) (i * Math.PI / 4);
                    float x1 = sunX + (float) Math.cos(ang) * sr * 1.30f;
                    float y1 = sunY + (float) Math.sin(ang) * sr * 1.30f;
                    float x2 = sunX + (float) Math.cos(ang) * sr * 1.62f;
                    float y2 = sunY + (float) Math.sin(ang) * sr * 1.62f;
                    c.drawLine(x1, y1, x2, y2, cbPaint);
                }
            }
            if (showCloud) {
                drawCbCloud(c, cx, cy + r * 0.15f, r * 1.58f, r * 0.80f, 0xFFFFF8FB, 0xFFFF8FB4, 2.0f * dens, a);
            }
            drawCbSparkle(c, cx + r * 0.66f, cy - r * 0.55f, r * 0.18f, 0xFFFF9DB8,
                    (int) (a * (0.55f + 0.45f * (float) Math.sin(phase * Math.PI * 2))));
            drawCbSparkle(c, cx - r * 0.62f, cy - r * 0.58f, r * 0.12f, 0xFFFFC0D0,
                    (int) (a * (0.45f + 0.35f * (float) Math.sin(phase * Math.PI * 2 + 2.1f))));
        } else if (ink) {
            // 墨：奶油太阳 + 黑云奶油描边；整枚图标轻微摇摆
            float wob = (float) Math.sin(phase * Math.PI * 2) * 2.2f;
            c.save();
            c.rotate(wob, cx, cy);
            float sunX = cx + r * 0.20f, sunY = cy - r * 0.32f, sr = r * 0.35f;
            if (showSun) {
                cbPaint.setStyle(Paint.Style.STROKE);
                cbPaint.setStrokeWidth(Math.max(1.2f, 0.8f * dens));
                cbPaint.setColor(0xFF060606);
                cbPaint.setAlpha(a);
                for (int i = 0; i < 8; i++) {
                    float ang = (float) (i * Math.PI / 4);
                    float x1 = sunX + (float) Math.cos(ang) * sr * 1.26f;
                    float y1 = sunY + (float) Math.sin(ang) * sr * 1.26f;
                    float x2 = sunX + (float) Math.cos(ang) * sr * 1.62f;
                    float y2 = sunY + (float) Math.sin(ang) * sr * 1.62f;
                    c.drawLine(x1, y1, x2, y2, cbPaint);
                }
                cbPaint.setStyle(Paint.Style.FILL);
                cbPaint.setColor(0xFFE9E6E2);
                c.drawCircle(sunX, sunY, sr, cbPaint);
                cbPaint.setStyle(Paint.Style.STROKE);
                cbPaint.setColor(0xFF060606);
                c.drawCircle(sunX, sunY, sr, cbPaint);
            }
            if (showCloud) {
                drawCbCloud(c, cx, cy + r * 0.15f, r * 1.62f, r * 0.80f, 0xFF060606, 0xFFE9E6E2, 1.2f * dens, a);
                cbPaint.setStyle(Paint.Style.STROKE);
                cbPaint.setStrokeWidth(Math.max(1f, 0.9f * dens));
                cbPaint.setColor(0xFF060606);
                cbPaint.setAlpha(a);
                c.drawLine(cx - r * 0.55f, cy + r * 0.82f, cx + r * 0.55f, cy + r * 0.82f, cbPaint);
            }
            c.restore();
        }
        drawCbWeatherExtra(c, cx, cy, r, a, ink, candy, pixel);
    }

    private void drawCbCloud(Canvas c, float cx, float cy, float w, float h,
                             int fill, int stroke, float sw, int alpha) {
        android.graphics.Path p = new android.graphics.Path();
        float l = cx - w / 2f, r = cx + w / 2f, t = cy - h / 2f, b = cy + h / 2f;
        p.moveTo(l, b);
        p.cubicTo(l - w * 0.12f, b, l - w * 0.10f, t + h * 0.52f, l + w * 0.10f, t + h * 0.52f);
        p.cubicTo(l + w * 0.12f, t + h * 0.12f, l + w * 0.34f, t, l + w * 0.50f, t + h * 0.24f);
        p.cubicTo(l + w * 0.62f, t - h * 0.10f, r - w * 0.04f, t + h * 0.04f, r - w * 0.14f, t + h * 0.44f);
        p.cubicTo(r + w * 0.04f, t + h * 0.54f, r + w * 0.02f, b, r - w * 0.20f, b);
        p.lineTo(l + w * 0.20f, b);
        p.close();
        cbPaint.setStyle(Paint.Style.FILL);
        cbPaint.setColor(fill);
        cbPaint.setAlpha(alpha);
        cbPaint.setPathEffect(null);
        c.drawPath(p, cbPaint);
        if (stroke != 0 && sw > 0f) {
            cbPaint.setStyle(Paint.Style.STROKE);
            cbPaint.setStrokeWidth(sw);
            cbPaint.setColor(stroke);
            cbPaint.setAlpha(alpha);
            c.drawPath(p, cbPaint);
        }
    }

    private void drawCbSparkle(Canvas c, float x, float y, float r, int color, int alpha) {
        if (alpha <= 3) return;
        android.graphics.Path p = new android.graphics.Path();
        p.moveTo(x, y - r);
        p.lineTo(x + r * 0.24f, y - r * 0.24f);
        p.lineTo(x + r, y);
        p.lineTo(x + r * 0.24f, y + r * 0.24f);
        p.lineTo(x, y + r);
        p.lineTo(x - r * 0.24f, y + r * 0.24f);
        p.lineTo(x - r, y);
        p.lineTo(x - r * 0.24f, y - r * 0.24f);
        p.close();
        cbPaint.setStyle(Paint.Style.FILL);
        cbPaint.setColor(color);
        cbPaint.setAlpha(alpha);
        cbPaint.setPathEffect(null);
        c.drawPath(p, cbPaint);
    }

    private void drawCbWeatherExtra(Canvas c, float cx, float cy, float r, int a,
                                    boolean ink, boolean candy, boolean pixel) {
        if (cbIcon == Weather.WX_OVERCAST || cbIcon == Weather.WX_FOG) {
            // 阴天/雾：太阳收起，再补一层云或三条雾线
            if (cbIcon == Weather.WX_OVERCAST) {
                drawCbCloud(c, cx - r * 0.18f, cy - r * 0.10f, r * 1.15f, r * 0.55f,
                        ink ? 0xFF060606 : (pixel ? 0xFF16233C : 0xFFF2F8FF),
                        ink ? 0x66E9E6E2 : (pixel ? 0x6635E1C8 : ((lightSkin || candySkin) ? 0x332457F5 : 0x33E84A7A)),
                        1f * dens, (int) (a * 0.55f));
            } else {
                cbPaint.setStyle(Paint.Style.STROKE);
                cbPaint.setStrokeWidth(Math.max(1f, 1.2f * dens));
                cbPaint.setColor(pixel ? 0xFF35E1C8 : (ink ? 0xFFE9E6E2 : 0xFF12233B));
                cbPaint.setAlpha((int) (a * 0.75f));
                for (int i = 0; i < 3; i++) {
                    float y = cy + r * (0.42f + i * 0.16f);
                    float w = r * (i == 1 ? 0.85f : 0.62f);
                    c.drawLine(cx - w, y, cx + w, y, cbPaint);
                }
            }
        }
        int rainCol = pixel ? 0xFF35E1C8 : (candy ? 0xFF8FB8FF : (ink ? 0xFF060606 : 0xFF2457F5));
        if (cbIcon == Weather.WX_RAIN) {
            cbPaint.setStyle(Paint.Style.STROKE);
            cbPaint.setStrokeWidth(Math.max(1.2f, 1.4f * dens));
            cbPaint.setColor(rainCol);
            cbPaint.setAlpha((int) (a * 0.85f));
            for (int i = -1; i <= 1; i++) {
                float x = cx + i * r * 0.40f;
                c.drawLine(x + r * 0.10f, cy + r * 0.42f, x - r * 0.08f, cy + r * 0.70f, cbPaint);
            }
        } else if (cbIcon == Weather.WX_SNOW) {
            cbPaint.setStyle(Paint.Style.FILL);
            cbPaint.setColor(rainCol);
            cbPaint.setAlpha((int) (a * 0.9f));
            for (int i = -1; i <= 1; i++) c.drawCircle(cx + i * r * 0.40f, cy + r * 0.55f, r * 0.055f, cbPaint);
        } else if (cbIcon == Weather.WX_THUNDER) {
            android.graphics.Path bolt = new android.graphics.Path();
            bolt.moveTo(cx + r * 0.10f, cy + r * 0.28f);
            bolt.lineTo(cx - r * 0.20f, cy + r * 0.60f);
            bolt.lineTo(cx + r * 0.02f, cy + r * 0.60f);
            bolt.lineTo(cx - r * 0.08f, cy + r * 0.88f);
            bolt.lineTo(cx + r * 0.25f, cy + r * 0.50f);
            bolt.lineTo(cx + r * 0.04f, cy + r * 0.50f);
            bolt.close();
            cbPaint.setStyle(Paint.Style.FILL);
            cbPaint.setColor(pixel ? 0xFFFFD166 : 0xFFFFD166);
            cbPaint.setAlpha(a);
            c.drawPath(bolt, cbPaint);
        }
    }

    private void drawClockBackWideLegacy(Canvas c, float W, float H, float p, java.util.Calendar cal) {
        float padX = W * 0.048f;
        float padY = H * 0.072f;
        float leftW = W * 0.487f;
        int month = cal.get(java.util.Calendar.MONTH) + 1;
        int year = cal.get(java.util.Calendar.YEAR);
        int today = cal.get(java.util.Calendar.DAY_OF_MONTH);

        // ── 左：月份标题「11月」+ 年份
        float e = cbEase(p * 1.6f);
        cbSmall.setTypeface(Typeface.DEFAULT);
        cbSmall.setTextAlign(Paint.Align.LEFT);
        cbSmall.setTextSize(H * 0.135f);
        cbSmall.setColor(sk(0xFFFFFFFF));
        cbSmall.setAlpha((int) (255 * e));
        String mt = month + "月";
        c.drawText(mt, padX, padY + H * 0.106f, cbSmall);
        float mtW = cbSmall.measureText(mt);   // 用大字号量出标题宽度，年份才不会压上来
        cbSmall.setTextSize(H * 0.042f);
        cbSmall.setAlpha((int) (110 * e));
        c.drawText(String.valueOf(year), padX + mtW + W * 0.016f,
                padY + H * 0.100f, cbSmall);

        // 标题下极细横线
        cbPaint.setStyle(Paint.Style.FILL);
        cbPaint.setColor(whiteBase ? 0xFF0F8F8E : 0xFFFFFFFF);
        cbPaint.setAlpha((int) (26 * e));
        c.drawRect(padX, padY + H * 0.129f, padX + leftW, padY + H * 0.129f + dens, cbPaint);

        // ── 星期表头（周末略亮）
        String[] wk = {"一", "二", "三", "四", "五", "六", "日"};
        float cellW = leftW / 7f;
        cbSmall.setTypeface(Typeface.DEFAULT);
        cbSmall.setTextSize(H * 0.044f);
        cbSmall.setTextAlign(Paint.Align.CENTER);
        float headY = padY + H * 0.190f;
        for (int i = 0; i < 7; i++) {
            cbSmall.setColor(sk(0xFFFFFFFF));
            cbSmall.setAlpha((int) ((i >= 5 ? 205 : 142) * e));
            c.drawText(wk[i], padX + cellW * (i + 0.5f), headY, cbSmall);
        }

        // ── 日期网格（周一为第一列），逐行上滑淡入
        java.util.Calendar first = (java.util.Calendar) cal.clone();
        first.set(java.util.Calendar.DAY_OF_MONTH, 1);
        int offset = (first.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7;
        int days = cal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH);
        int rows = Math.max(4, (offset + days + 6) / 7);
        float gridTop = headY + H * 0.024f;
        float rowH = (H - padY * 0.55f - gridTop) / rows;
        float maxR = Math.min(cellW, rowH) * 0.66f;

        for (int d = 1; d <= days; d++) {
            int idx = offset + d - 1;
            int rr = idx / 7, col = idx % 7;
            float cx = padX + cellW * (col + 0.5f);
            float cy = gridTop + rowH * (rr + 0.5f);
            float ap = cbEase((p - 0.12f - rr * 0.030f) / 0.42f);
            float dy = (1 - ap) * H * 0.030f;
            float fs = Math.min(cellW, rowH) * 0.62f;
            cbSmall.setTextAlign(Paint.Align.CENTER);
            cbSmall.setTextSize(fs);
            if (d == today) {
                // 今天：白圆从中心弹出（带一点回弹）
                float bp = cbOvershoot((p - 0.55f) / 0.30f);
                float r = maxR * bp;
                cbPaint.setStyle(Paint.Style.FILL);
                cbPaint.setColor(moonSkin ? 0xFF7FB8F0 : (ronovaSkin ? RN_ROSE : (whiteBase ? 0xFF0F8F8E : 0xFFFFFFFF)));
                cbPaint.setAlpha((int) (255 * Math.min(1f, ap + 0.35f)));
                if (r > 0.5f) c.drawCircle(cx, cy, r, cbPaint);
                cbSmall.setColor(moonSkin ? 0xFF081128 : (ronovaSkin ? RN_PEARL : (tileColor != 0 ? tileColor : accent)));
                cbSmall.setAlpha((int) (255 * Math.min(1f, bp * 1.7f)));
            } else {
                cbSmall.setColor(sk(0xFFFFFFFF));
                cbSmall.setAlpha((int) ((col >= 5 ? 242 : 214) * ap));
            }
            c.drawText(String.valueOf(d), cx, cy + dy + fs * 0.35f, cbSmall);
        }

        // ── 右：天气卡（半透明白，圆角，从右滑入）
        float cardL = padX + leftW + W * 0.028f;
        float cardW = W - padX - cardL;
        float cardT = padY + H * 0.006f;
        float cardB = H - padY * 0.72f;
        float cp = cbEase((p - 0.06f) / 0.52f);
        float slide = (1 - cp) * W * 0.070f;
        float rad = H * 0.075f;

        cbPaint.setStyle(Paint.Style.FILL);
        cbPaint.setColor(whiteBase ? 0xFF0F8F8E : 0xFFFFFFFF);
        cbPaint.setAlpha((int) (20 * cp));
        c.drawRoundRect(cardL + slide, cardT, cardL + cardW + slide, cardB, rad, rad, cbPaint);

        float wx = cardL + cardW * 0.5f + slide;

        // 城市（卡片顶部）
        cbSmall.setTextAlign(Paint.Align.CENTER);
        cbSmall.setTypeface(Typeface.DEFAULT);
        cbSmall.setTextSize(H * 0.044f);
        cbSmall.setColor(sk(0xFFFFFFFF));
        cbSmall.setAlpha((int) (118 * cp));
        c.drawText(cbCity, wx, cardT + H * 0.082f, cbSmall);

        // 天气图标
        drawWxIcon(c, wx, cardT + H * 0.190f, H * 0.092f, cp, cbIcon);

        // 温度：超大字，淡入 + 轻微上移
        float tp = cbEase((p - 0.15f) / 0.50f);
        float tdy = (1 - tp) * H * 0.045f;
        cbBig.setTypeface(Typeface.DEFAULT);
        cbBig.setTextAlign(Paint.Align.CENTER);
        cbBig.setTextSize(H * 0.232f);
        cbBig.setColor(pixelSkin ? 0xFF22E1FF : (candySkin ? candyInk : (whiteBase ? 0xFF0B7A79 : 0xFFFFFFFF)));
        cbBig.setAlpha((int) (255 * tp));
        c.drawText(cbTemp.isEmpty() ? "--" : cbTemp, wx, cardT + H * 0.532f + tdy, cbBig);

        // 天气状况
        cbSmall.setTypeface(Typeface.DEFAULT);
        cbSmall.setTextSize(H * 0.052f);
        cbSmall.setColor(sk(0xFFFFFFFF));
        cbSmall.setAlpha((int) (190 * cbEase((p - 0.30f) / 0.45f)));
        c.drawText(cbCond, wx, cardT + H * 0.658f, cbSmall);

        // 底部细线
        float dp = cbEase((p - 0.42f) / 0.45f);
        cbPaint.setColor(whiteBase ? 0xFF0F8F8E : 0xFFFFFFFF);
        cbPaint.setAlpha((int) (16 * dp));
        c.drawRect(cardL + cardW * 0.22f + slide, cardT + H * 0.726f,
                cardL + cardW * 0.78f + slide, cardT + H * 0.726f + dens, cbPaint);

        // 今天星期
        String[] wkn = {"周日", "周一", "周二", "周三", "周四", "周五", "周六"};
        cbSmall.setTextSize(H * 0.042f);
        cbSmall.setAlpha((int) (140 * cbEase((p - 0.48f) / 0.42f)));
        c.drawText(wkn[cal.get(java.util.Calendar.DAY_OF_WEEK) - 1], wx, cardT + H * 0.818f, cbSmall);

        cbSmall.setTextAlign(Paint.Align.LEFT);
    }

    /** 天气图标：全部代码自绘，alpha 跟随入场进度 */
    private void drawWxIcon(Canvas c, float cx, float cy, float r, float alpha, int type) {
        int a = (int) (255 * alpha);
        if (a <= 4) return;
        cbPaint.setStyle(Paint.Style.FILL);
        if (whiteBase) { cbPaint.setColor(0xFF0F8F8E); }
        switch (type) {
            case Weather.WX_SUN: {
                cbPaint.setColor(whiteBase ? 0xFF0F8F8E : 0xFFFFFFFF);
                cbPaint.setAlpha(a);
                c.drawCircle(cx, cy, r * 0.40f, cbPaint);
                for (int i = 0; i < 12; i++) {
                    c.save();
                    c.rotate(i * 30f, cx, cy);
                    c.drawRect(cx - r * 0.028f, cy - r * 0.95f, cx + r * 0.028f, cy - r * 0.63f, cbPaint);
                    c.restore();
                }
                break;
            }
            case Weather.WX_CLOUD: {
                drawCloudShape(c, cx, cy + r * 0.05f, r * 0.92f, a);
                break;
            }
            case Weather.WX_OVERCAST: {
                drawCloudShape(c, cx - r * 0.20f, cy - r * 0.18f, r * 0.62f, (int) (a * 0.55f));
                drawCloudShape(c, cx + r * 0.12f, cy + r * 0.08f, r * 0.95f, a);
                break;
            }
            case Weather.WX_RAIN: {
                drawCloudShape(c, cx, cy - r * 0.12f, r * 0.90f, a);
                cbPaint.setColor(whiteBase ? 0xFF0F8F8E : 0xFFFFFFFF);
                cbPaint.setAlpha((int) (a * 0.85f));
                for (int i = -1; i <= 1; i++) {
                    float x = cx + i * r * 0.42f;
                    c.save();
                    c.rotate(18f, x, cy + r * 0.5f);
                    c.drawRect(x - r * 0.026f, cy + r * 0.32f, x + r * 0.026f, cy + r * 0.70f, cbPaint);
                    c.restore();
                }
                break;
            }
            case Weather.WX_SNOW: {
                drawCloudShape(c, cx, cy - r * 0.12f, r * 0.90f, a);
                cbPaint.setColor(whiteBase ? 0xFF0F8F8E : 0xFFFFFFFF);
                cbPaint.setAlpha((int) (a * 0.85f));
                for (int i = -1; i <= 1; i++) c.drawCircle(cx + i * r * 0.44f, cy + r * 0.52f, r * 0.075f, cbPaint);
                break;
            }
            case Weather.WX_FOG: {
                cbPaint.setColor(whiteBase ? 0xFF0F8F8E : 0xFFFFFFFF);
                for (int i = 0; i < 3; i++) {
                    cbPaint.setAlpha(i == 1 ? a : (int) (a * 0.6f));
                    float y = cy - r * 0.30f + i * r * 0.36f;
                    float w = r * (i == 1 ? 0.92f : 0.72f);
                    c.drawRoundRect(cx - w, y - r * 0.045f, cx + w, y + r * 0.045f, r * 0.045f, r * 0.045f, cbPaint);
                }
                break;
            }
            default: {   // 雷阵雨
                drawCloudShape(c, cx, cy - r * 0.14f, r * 0.90f, a);
                android.graphics.Path bolt = new android.graphics.Path();
                bolt.moveTo(cx + r * 0.10f, cy + r * 0.28f);
                bolt.lineTo(cx - r * 0.22f, cy + r * 0.62f);
                bolt.lineTo(cx + r * 0.02f, cy + r * 0.62f);
                bolt.lineTo(cx - r * 0.10f, cy + r * 0.92f);
                bolt.lineTo(cx + r * 0.26f, cy + r * 0.50f);
                bolt.lineTo(cx + r * 0.03f, cy + r * 0.50f);
                bolt.close();
                cbPaint.setColor(whiteBase ? 0xFF0F8F8E : 0xFFFFFFFF);
                cbPaint.setAlpha(a);
                c.drawPath(bolt, cbPaint);
                break;
            }
        }
    }

    private void drawCloudShape(Canvas c, float cx, float cy, float r, int a) {
        cbPaint.setStyle(Paint.Style.FILL);
        cbPaint.setColor(whiteBase ? 0xFF0F8F8E : 0xFFFFFFFF);
        cbPaint.setAlpha(a);
        c.drawCircle(cx - r * 0.30f, cy - r * 0.08f, r * 0.33f, cbPaint);
        c.drawCircle(cx + r * 0.02f, cy - r * 0.26f, r * 0.42f, cbPaint);
        c.drawCircle(cx + r * 0.38f, cy - r * 0.04f, r * 0.30f, cbPaint);
        c.drawRoundRect(cx - r * 0.62f, cy - r * 0.06f, cx + r * 0.70f, cy + r * 0.28f, r * 0.18f, r * 0.18f, cbPaint);
    }

    // ---------- SETTINGS ----------
    private void drawDesignSettings(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        if (sz == SZ_SMALL) {
            drawGear(c, cx, cy, Math.min(getWidth(), getHeight()) * 0.28f, designPhase * 360f);
        } else if (sz == SZ_MEDIUM) {
            designPaint.setStyle(Paint.Style.STROKE);
            designPaint.setStrokeWidth(1.5f * dens);
            designPaint.setColor(sk(0x88FFFFFF));
            float r = Math.min(getWidth(), getHeight()) * 0.36f;
            c.drawCircle(cx, cy, r, designPaint);
            drawGear(c, cx, cy, r * 0.6f, designPhase * 360f);
        } else {
            drawGear(c, cx - getWidth() * 0.12f, cy, Math.min(getWidth(), getHeight()) * 0.28f, designPhase * 360f);
            drawGear(c, cx + getWidth() * 0.14f, cy + getHeight() * 0.12f,
                    Math.min(getWidth(), getHeight()) * 0.18f, -designPhase * 540f);
            float sy = getHeight() * designPhase;
            designPaint.setStyle(Paint.Style.FILL);
            designPaint.setColor(sk(0x55FFFFFF));
            c.drawRect(0, sy, getWidth(), sy + 2 * dens, designPaint);
        }
    }
    private void drawGear(Canvas c, float cx, float cy, float r, float deg) {
        c.save(); c.translate(cx, cy); c.rotate(deg);
        designPaint.setStyle(Paint.Style.FILL);
        designPaint.setColor(sk(Color.WHITE));
        c.drawCircle(0, 0, r * 0.72f, designPaint);
        for (int i = 0; i < 8; i++) {
            c.save(); c.rotate(i * 45f);
            c.drawRect(-r * 0.13f, -r * 1.05f, r * 0.13f, -r * 0.62f, designPaint);
            c.restore();
        }
        designPaint.setColor(tileColor != 0 ? tileColor : accent);
        c.drawCircle(0, 0, r * 0.3f, designPaint);
        c.restore();
    }

    // ---------- MORE ----------
    private void drawDesignMore(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        if (sz == SZ_SMALL) {
            c.save(); c.translate(cx, cy); c.rotate(designPhase * 360f);
            drawPlusGlyph(c, Math.min(getWidth(), getHeight()) * 0.22f);
            c.restore();
        } else if (sz == SZ_MEDIUM) {
            designPaint.setStyle(Paint.Style.STROKE);
            designPaint.setColor(sk(0x88FFFFFF));
            designPaint.setStrokeWidth(1.5f * dens);
            c.drawCircle(cx, cy, Math.min(getWidth(), getHeight()) * 0.34f + (float) Math.sin(designPhase * Math.PI * 2) * 4 * dens, designPaint);
            drawPlusGlyph(c, Math.min(getWidth(), getHeight()) * 0.2f);
        } else {
            drawPlusGlyph(c, Math.min(getWidth(), getHeight()) * 0.18f);
            float g = getWidth() * 0.12f;
            for (int i = 0; i < 9; i++) {
                float x = cx - g + (i % 3) * g, y = cy + g * 0.4f + (i / 3) * g;
                designPaint.setStyle(Paint.Style.FILL);
                designPaint.setColor(sk(0x66FFFFFF));
                c.drawRoundRect(x, y, x + g * 0.7f, y + g * 0.7f, 3 * dens, 3 * dens, designPaint);
            }
        }
    }
    private void drawPlusGlyph(Canvas c, float r) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        designPaint.setStyle(Paint.Style.FILL);
        designPaint.setColor(sk(Color.WHITE));
        c.drawRect(cx - r, cy - 2 * dens, cx + r, cy + 2 * dens, designPaint);
        c.drawRect(cx - 2 * dens, cy - r, cx + 2 * dens, cy + r, designPaint);
    }

    // ---------- CALC ----------
    private void drawDesignCalc(Canvas c) {
        if (sz == SZ_SMALL) {
            c.save();
            float s = 1f + (float) Math.sin(designPhase * Math.PI * 2) * 0.08f;
            c.translate(getWidth() / 2f, getHeight() / 2f); c.scale(s, s);
            designPaint.setStyle(Paint.Style.STROKE); designPaint.setColor(sk(Color.WHITE));
            designPaint.setStrokeWidth(2 * dens);
            float r = Math.min(getWidth(), getHeight()) * 0.22f;
            c.drawRect(-r, -r * 1.2f, r, r * 1.2f, designPaint);
            c.drawRect(-r * 0.7f, -r * 0.9f, r * 0.7f, -r * 0.5f, designPaint);
            for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++)
                c.drawCircle(-r * 0.6f + j * r * 0.6f, -r * 0.1f + i * r * 0.5f, 2 * dens, designPaint);
            c.restore();
        } else {
            int cols = 4, rows = sz == SZ_WIDE ? 4 : 3;
            String[] keys = sz == SZ_WIDE ? CALC_KEYS_WIDE : CALC_KEYS_TALL;
            float top = sz == SZ_WIDE ? getHeight() * 0.30f : getHeight() * 0.34f;
            if (sz == SZ_WIDE) {
                designPaint.setStyle(Paint.Style.FILL); designPaint.setColor(sk(0xFF111116));
                c.drawRoundRect(getWidth()*0.06f, getHeight()*0.12f, getWidth()*0.60f, getHeight()*0.28f, 6*dens,6*dens,designPaint);
                digitPaint.setTextSize(30 * dens); digitPaint.setTextAlign(Paint.Align.RIGHT);
                c.drawText("1,488", getWidth()*0.56f, getHeight()*0.26f, digitPaint);
                digitPaint.setTextSize(11*dens);
                c.drawText("1,280 + 256 − 48", getWidth()*0.56f, getHeight()*0.18f, digitPaint);
                digitPaint.setTextAlign(Paint.Align.LEFT);
            } else {
                designPaint.setStyle(Paint.Style.FILL); designPaint.setColor(sk(0xFF111116));
                c.drawRoundRect(getWidth()*0.1f, getHeight()*0.08f, getWidth()*0.9f, getHeight()*0.26f, 6*dens,6*dens,designPaint);
                digitPaint.setTextSize(20*dens); digitPaint.setTextAlign(Paint.Align.RIGHT);
                c.drawText("512", getWidth()*0.84f, getHeight()*0.23f, digitPaint);
                digitPaint.setTextAlign(Paint.Align.LEFT);
            }
            float kx = getWidth()*0.08f, kw = sz==SZ_WIDE ? getWidth()*0.13f : getWidth()*0.19f;
            float kh = (getHeight()-top-getHeight()*0.06f)/rows - 4*dens;
            digitPaint.setTextSize(15*dens); digitPaint.setTextAlign(Paint.Align.CENTER);
            for (int i=0;i<keys.length;i++){
                float x=kx+(i%cols)*(kw+4*dens), y=top+(i/cols)*(kh+4*dens);
                designPaint.setStyle(Paint.Style.FILL);
                designPaint.setColor(i%4==3 ? 0x55FFFFFF : 0x22FFFFFF);
                c.drawRoundRect(x,y,x+kw,y+kh,5*dens,5*dens,designPaint);
                digitPaint.setColor(sk(Color.WHITE));
                c.drawText(keys[i], x+kw/2, y+kh*0.68f, digitPaint);
            }
            digitPaint.setTextAlign(Paint.Align.LEFT); digitPaint.setColor(sk(Color.WHITE));
        }
    }
    // ---------- NOTES ----------
    private void drawDesignNotes(Canvas c) {
        float cx=getWidth()/2f, cy=getHeight()/2f;
        if(sz==SZ_SMALL){
            c.save(); c.translate((float)Math.sin(designPhase*Math.PI*4)*3*dens,0);
            designPaint.setStyle(Paint.Style.FILL);
            designPaint.setColor(pixelSkin ? 0xFF1C1C36 : sk(Color.WHITE));
            c.drawRect(cx-12*dens,cy-16*dens,cx+12*dens,cy+16*dens,designPaint);
            designPaint.setColor(pixelSkin ? 0xFFFF2E88 : (tileColor!=0?tileColor:accent));
            for(int i=0;i<3;i++) c.drawRect(cx-8*dens,cy-10*dens+i*8*dens,cx+8*dens,cy-8*dens+i*8*dens,designPaint);
            c.restore();
        }else{
            int n=sz==SZ_WIDE?3:2;
            String[] notes={"买牛奶 🥛","开会 14:00","回电话"};
            for(int i=0;i<n;i++){
                float a=(designPhase*3-i)>0?1f:Math.max(0f,designPhase*3-i+1);
                float y=getHeight()*(0.18f+i*0.24f);
                designPaint.setStyle(Paint.Style.FILL);
                designPaint.setColor(pixelSkin ? ((int)(255*a)<<24 | 0x1C1C36)
                        : (lightSkin ? ((int)(215*a)<<24 | 0xF4F7FB) : ((int)(255*a)<<24 | 0xFFFFFF)));
                c.drawRoundRect(getWidth()*0.08f,y,getWidth()*0.92f,y+getHeight()*(sz==SZ_WIDE?0.16f:0.28f),6*dens,6*dens,designPaint);
                infoPaint.setAlpha((int)(255*a));
                if (pixelSkin) infoPaint.setColor(0xFFE9E6FF);
                infoPaint.setTextSize((sz==SZ_WIDE?16:13)*dens);
                c.drawText(notes[i],getWidth()*0.14f,y+getHeight()*0.10f,infoPaint);
                infoPaint.setAlpha(255);
            }
        }
    }
    // ---------- FILES ----------
    private void drawDesignFiles(Canvas c) {
        float cx=getWidth()/2f, cy=getHeight()/2f;
        c.save();
        if(sz==SZ_SMALL) c.translate(0,(float)Math.sin(designPhase*Math.PI*2)*4*dens);
        else if(sz==SZ_MEDIUM) c.rotate((float)Math.sin(designPhase*Math.PI*2)*8);
        drawFolder(c,cx,cy,Math.min(getWidth(),getHeight())*(sz==SZ_WIDE?0.22f:0.3f));
        c.restore();
        if(sz==SZ_WIDE){
            for(int i=0;i<3;i++){
                float t=(designPhase*2-i*0.3f)%1f; if(t<0)t+=1;
                float x=cx+getWidth()*0.08f+(1-t)*getWidth()*0.25f;
                float y=cy-getHeight()*0.1f+i*getHeight()*0.12f;
                designPaint.setStyle(Paint.Style.FILL); designPaint.setColor(sk(0xCCFFFFFF));
                c.drawRoundRect(x,y,x+14*dens,y+18*dens,2*dens,2*dens,designPaint);
            }
        }
    }
    private void drawFolder(Canvas c,float cx,float cy,float r){
        designPaint.setStyle(Paint.Style.FILL); designPaint.setColor(sk(Color.WHITE));
        c.drawRoundRect(cx-r,cy-r*0.7f,cx+r,cy+r,4*dens,4*dens,designPaint);
        c.drawRect(cx-r,cy-r,cx-r*0.1f,cy-r*0.6f,designPaint);
    }
    // ---------- CONTACTS ----------
    private void drawDesignContacts(Canvas c) {
        float cx=getWidth()/2f, cy=getHeight()*0.4f;
        if(sz==SZ_SMALL){
            c.save(); float s=1f+(float)Math.sin(designPhase*Math.PI*2)*0.1f;
            c.translate(cx,cy); c.scale(s,s); drawAvatar(c,0,0,Math.min(getWidth(),getHeight())*0.24f); c.restore();
        }else if(sz==SZ_MEDIUM){
            drawAvatar(c,cx,cy,getHeight()*0.16f);
            infoPaint.setTextSize(12*dens); infoPaint.setTextAlign(Paint.Align.CENTER);
            String line = contactRows.length == 0 ? "暂无联系人" : formatContact(contactRows[0], true);
            c.drawText(line,cx,getHeight()*0.76f,infoPaint);
            infoPaint.setTextAlign(Paint.Align.LEFT);
        }else{
            drawAvatar(c,getWidth()*0.26f,cy,getHeight()*0.18f);
            if (contactRows.length == 0) {
                infoPaint.setTextSize(13*dens);
                c.drawText(contactsGranted ? "暂无联系人" : "暂无联系人 · 去授权通讯录",
                        getWidth()*0.44f, getHeight()*0.55f, infoPaint);
            } else {
                for(int i=0;i<Math.min(3,contactRows.length);i++){
                    float y=getHeight()*(0.52f+i*0.15f);
                    designPaint.setStyle(Paint.Style.FILL); designPaint.setColor(sk(0x33FFFFFF));
                    c.drawRoundRect(getWidth()*0.44f,y,getWidth()*0.95f,y+getHeight()*0.11f,4*dens,4*dens,designPaint);
                    infoPaint.setTextSize(12*dens);
                    c.drawText(formatContact(contactRows[i], false),getWidth()*0.46f,y+getHeight()*0.08f,infoPaint);
                }
            }
        }
    }

    /** name|phone → 「王  王强 138****2211」/「王强 · 138****2211」 */
    private String formatContact(String raw, boolean compact) {
        if (raw == null || raw.isEmpty()) return "暂无联系人";
        String name = raw, phone = "";
        int bar = raw.indexOf('|');
        if (bar >= 0) { name = raw.substring(0, bar); phone = raw.substring(bar + 1); }
        if (name.isEmpty()) name = "联系人";
        if (compact) return phone.isEmpty() ? name : name + " · " + phone;
        String lead = TextUtil.firstGlyph(name);
        return lead + "  " + name + (phone.isEmpty() ? "" : " " + phone);
    }
    private void drawAvatar(Canvas c,float cx,float cy,float r){
        designPaint.setStyle(Paint.Style.STROKE); designPaint.setColor(sk(Color.WHITE)); designPaint.setStrokeWidth(2*dens);
        c.drawCircle(cx,cy-r*0.3f,r*0.45f,designPaint);
        c.drawArc(cx-r*0.8f,cy+r*0.1f,cx+r*0.8f,cy+r*1.2f,180f,180f,false,designPaint);
    }
    // ---------- RECORDER ----------
    private void drawDesignRecorder(Canvas c) {
        float cx=getWidth()/2f, cy=getHeight()/2f;
        if(sz==SZ_SMALL){
            drawMic(c,cx,cy,Math.min(getWidth(),getHeight())*0.2f);
            designPaint.setStyle(Paint.Style.FILL); designPaint.setColor(sk(Color.WHITE));
            designPaint.setAlpha(designPhase<0.5f?255:60);
            c.drawCircle(getWidth()*0.22f,getHeight()*0.2f,4*dens,designPaint);
            designPaint.setAlpha(255);
        }else{
            drawMic(c,cx,getHeight()*0.28f,getHeight()*0.12f);
            int bars=sz==SZ_WIDE?10:6;
            float bw=getWidth()*0.06f, gap=getWidth()*0.01f;
            float total=bars*bw+(bars-1)*gap; float sx=cx-total/2;
            for(int i=0;i<bars;i++){
                float h=getHeight()*(0.12f+0.28f*(0.5f+0.5f*(float)Math.sin(designPhase*Math.PI*4+i*0.7f)));
                designPaint.setStyle(Paint.Style.FILL); designPaint.setColor(sk(Color.WHITE));
                c.drawRoundRect(sx+i*(bw+gap),getHeight()*0.62f-h/2,sx+i*(bw+gap)+bw,getHeight()*0.62f+h/2,bw/2,bw/2,designPaint);
            }
        }
    }
    private void drawMic(Canvas c,float cx,float cy,float r){
        designPaint.setStyle(Paint.Style.STROKE); designPaint.setColor(sk(Color.WHITE)); designPaint.setStrokeWidth(2.5f*dens);
        c.drawRoundRect(cx-r*0.4f,cy-r,cx+r*0.4f,cy+r*0.2f,r*0.4f,r*0.4f,designPaint);
        c.drawArc(cx-r*0.7f,cy-r*0.3f,cx+r*0.7f,cy+r*0.9f,0f,180f,false,designPaint);
    }
    // ---------- CALENDAR ----------
    private void drawDesignCalendar(Canvas c) {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        int day = cal.get(java.util.Calendar.DAY_OF_MONTH);
        int month = cal.get(java.util.Calendar.MONTH) + 1;
        int year = cal.get(java.util.Calendar.YEAR);
        int dow = cal.get(java.util.Calendar.DAY_OF_WEEK);
        String[] weekdays = {"一", "二", "三", "四", "五", "六", "日"};
        String weekday = weekdays[(dow + 5) % 7];
        float W = getWidth(), H = getHeight();
        int base = tileColor != 0 ? tileColor : accent;

        if (sz == SZ_SMALL) {
            // 1×1：月 + 大日期 + 星期，像一张撕页日历
            calSmallPaint.setTextAlign(Paint.Align.CENTER);
            calSmallPaint.setTextSize(8 * dens);
            calSmallPaint.setColor(sk(0xFFFFFFFF));
            calSmallPaint.setAlpha(185);
            c.drawText(month + "月", W / 2f, H * 0.18f, calSmallPaint);

            calTitlePaint.setTextAlign(Paint.Align.CENTER);
            calTitlePaint.setTextSize(Math.min(W, H) * 0.45f);
            calTitlePaint.setColor(sk(0xFFFFFFFF));
            calTitlePaint.setAlpha(255);
            c.drawText(String.valueOf(day), W / 2f, H * 0.65f, calTitlePaint);

            calSmallPaint.setTextSize(8 * dens);
            calSmallPaint.setAlpha(150);
            c.drawText(weekday, W / 2f, H * 0.84f, calSmallPaint);
            return;
        }

        if (sz == SZ_MEDIUM) {
            // 2×2：完整月历，今天用白色圆片标记；周末日期稍淡
            float pad = 12 * dens;
            float titleY = H * 0.285f;
            calTitlePaint.setTextAlign(Paint.Align.LEFT);
            calTitlePaint.setTextSize(19 * dens);
            calTitlePaint.setColor(sk(0xFFFFFFFF));
            calTitlePaint.setAlpha(255);
            c.drawText(month + "月", pad, titleY, calTitlePaint);

            calSmallPaint.setTextAlign(Paint.Align.RIGHT);
            calSmallPaint.setTextSize(9 * dens);
            calSmallPaint.setColor(sk(0xFFFFFFFF));
            calSmallPaint.setAlpha(170);
            c.drawText(String.valueOf(year), W - pad, H * 0.274f, calSmallPaint);

            designPaint.setStyle(Paint.Style.STROKE);
            designPaint.setColor(sk(0x2EFFFFFF));
            designPaint.setStrokeWidth(Math.max(1f, 0.8f * dens));
            c.drawLine(pad, H * 0.335f, W - pad, H * 0.335f, designPaint);

            float colW = (W - pad * 2) / 7f;
            calSmallPaint.setTextAlign(Paint.Align.CENTER);
            calSmallPaint.setTextSize(7.6f * dens);
            calSmallPaint.setColor(sk(0xFFFFFFFF));
            for (int i = 0; i < 7; i++) {
                calSmallPaint.setAlpha(i >= 5 ? 140 : 205);
                c.drawText(weekdays[i], pad + colW * (i + 0.5f), H * 0.425f, calSmallPaint);
            }

            java.util.Calendar first = (java.util.Calendar) cal.clone();
            first.set(java.util.Calendar.DAY_OF_MONTH, 1);
            int offset = (first.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7; // 周一为一周起点
            int days = cal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH);
            int rows = Math.max(4, (offset + days + 6) / 7);
            float gridTop = H * 0.475f;
            float gridBottom = H - 10 * dens;
            float rowH = (gridBottom - gridTop) / rows;
            float numSize = Math.min(9.2f * dens, rowH * 0.66f);
            calNumPaint.setTextAlign(Paint.Align.CENTER);
            calNumPaint.setTextSize(numSize);

            for (int d = 1; d <= days; d++) {
                int idx = offset + d - 1;
                int row = idx / 7, col = idx % 7;
                float cx = pad + colW * (col + 0.5f);
                float cy = gridTop + rowH * (row + 0.5f);
                if (d == day) {
                    float r = Math.min(colW * 0.43f, rowH * 0.43f);
                    designPaint.setStyle(Paint.Style.FILL);
                    designPaint.setColor(pixelSkin ? 0xFFFF2E88 : sk(0xFFFFFFFF));
                    designPaint.setAlpha(255);
                    c.drawCircle(cx, cy, r, designPaint);
                    calNumPaint.setColor(pixelSkin ? 0xFFFFFFFF : calendarTodayInk(base));
                } else {
                    calNumPaint.setColor(sk(0xFFFFFFFF));
                    calNumPaint.setAlpha(col >= 5 ? 155 : 235);
                }
                c.drawText(String.valueOf(d), cx, cy + numSize * 0.36f, calNumPaint);
                calNumPaint.setAlpha(255);
            }
            return;
        }

        // 4×2：左侧大日期，右侧接下来的日程
        float pad = 12 * dens;
        calSmallPaint.setTextAlign(Paint.Align.LEFT);
        calSmallPaint.setTextSize(8.5f * dens);
        calSmallPaint.setColor(sk(0xFFFFFFFF));
        calSmallPaint.setAlpha(165);
        c.drawText("今天", pad, H * 0.18f, calSmallPaint);

        calTitlePaint.setTextAlign(Paint.Align.LEFT);
        calTitlePaint.setTextSize(42 * dens);
        calTitlePaint.setColor(sk(0xFFFFFFFF));
        calTitlePaint.setAlpha(255);
        c.drawText(String.valueOf(day), pad, H * 0.59f, calTitlePaint);

        calSmallPaint.setTextSize(9.5f * dens);
        calSmallPaint.setAlpha(225);
        c.drawText(month + "月 " + year + " · 星期" + weekday, pad, H * 0.735f, calSmallPaint);

        float leftW = W * 0.44f;
        designPaint.setStyle(Paint.Style.STROKE);
        designPaint.setColor(sk(0x2EFFFFFF));
        designPaint.setStrokeWidth(Math.max(1f, 0.8f * dens));
        c.drawLine(leftW, H * 0.18f, leftW, H * 0.82f, designPaint);

        float rx = leftW + 16 * dens;
        float maxTextW = W - pad - rx - 10 * dens;
        calSmallPaint.setTextAlign(Paint.Align.LEFT);
        calSmallPaint.setTextSize(8.5f * dens);
        calSmallPaint.setAlpha(160);
        c.drawText("接下来", rx, H * 0.235f, calSmallPaint);

        for (int i = 0; i < 2; i++) {
            float rowY = H * 0.43f + i * H * 0.22f;
            designPaint.setStyle(Paint.Style.FILL);
            designPaint.setColor(i == 0 ? 0x55FFFFFF : 0x2EFFFFFF);
            c.drawCircle(rx + 2 * dens, rowY - 3 * dens, 2.2f * dens, designPaint);

            String text;
            if (i < calendarEvents.length && calendarEvents[i] != null && !calendarEvents[i].isEmpty()) {
                text = calendarEvents[i];
            } else if (i == 0) {
                text = calendarGranted ? "今天没有日程" : "授权日历后显示日程";
            } else {
                text = "";
            }
            if (!text.isEmpty()) {
                calSmallPaint.setTextSize(10.5f * dens);
                calSmallPaint.setAlpha(i == 0 ? 235 : 185);
                CharSequence clipped = TextUtils.ellipsize(text, calSmallPaint, maxTextW, TextUtils.TruncateAt.END);
                c.drawText(clipped.toString(), rx + 10 * dens, rowY, calSmallPaint);
            }
        }
    }

    /** 今天日期在白色圆片上的深色字，跟随磁贴底色 */
    private int calendarTodayInk(int baseColor) {
        int r = Math.max(0, Math.min(255, (int) (Color.red(baseColor) * 0.28f)));
        int g = Math.max(0, Math.min(255, (int) (Color.green(baseColor) * 0.28f)));
        int b = Math.max(0, Math.min(255, (int) (Color.blue(baseColor) * 0.28f)));
        return Color.rgb(r, g, b);
    }

    // ---------- SMS ----------
    private void drawDesignSms(Canvas c) {
        float cx=getWidth()/2f, cy=getHeight()/2f;
        if(sz==SZ_SMALL){
            drawBubble(c,cx,cy,Math.min(getWidth(),getHeight())*0.28f);
            if (badge > 0) {
                designPaint.setStyle(Paint.Style.FILL); designPaint.setColor(sk(0xFFE63333));
                c.drawCircle(getWidth()*0.8f,getHeight()*0.22f,9*dens,designPaint);
                digitPaint.setTextSize(11*dens); digitPaint.setTextAlign(Paint.Align.CENTER);
                c.drawText(String.valueOf(badge),getWidth()*0.8f,getHeight()*0.22f+4*dens,digitPaint);
                digitPaint.setTextAlign(Paint.Align.LEFT);
            }
        }else if(sz==SZ_MEDIUM){
            drawBubble(c,getWidth()*0.24f,getHeight()*0.28f,getHeight()*0.1f);
            float slide=(float)Math.sin(designPhase*Math.PI)*6*dens;
            infoPaint.setTextSize(16*dens);
            c.drawText(smsFrom.isEmpty()?"暂无未读":smsFrom,getWidth()*0.08f+slide,getHeight()*0.72f,infoPaint);
            infoPaint.setTextSize(12*dens); infoPaint.setAlpha(200);
            c.drawText(smsText.isEmpty()?"授权短信后可显示":smsText,getWidth()*0.08f+slide,getHeight()*0.84f,infoPaint);
            infoPaint.setAlpha(255);
        }else{
            drawBubble(c,getWidth()*0.16f,getHeight()*0.3f,getHeight()*0.12f);
            if (badge > 0) {
                designPaint.setStyle(Paint.Style.FILL); designPaint.setColor(sk(0xFFE63333));
                float br=20*dens+(float)Math.sin(designPhase*Math.PI*2)*3*dens;
                c.drawCircle(getWidth()*0.86f,getHeight()*0.28f,br,designPaint);
                digitPaint.setTextSize(20*dens); digitPaint.setTextAlign(Paint.Align.CENTER);
                c.drawText(String.valueOf(badge),getWidth()*0.86f,getHeight()*0.28f+7*dens,digitPaint);
                digitPaint.setTextAlign(Paint.Align.LEFT);
            }
            infoPaint.setTextSize(24*dens);
            c.drawText(smsFrom.isEmpty()?"暂无未读":smsFrom,getWidth()*0.08f,getHeight()*0.66f,infoPaint);
            infoPaint.setTextSize(15*dens); infoPaint.setAlpha(210);
            c.drawText(smsText.isEmpty()?"授权短信后可显示":smsText,getWidth()*0.08f,getHeight()*0.80f,infoPaint);
            infoPaint.setAlpha(255);
        }
    }
    private void drawBubble(Canvas c,float cx,float cy,float r){
        designPaint.setStyle(Paint.Style.FILL); designPaint.setColor(sk(Color.WHITE));
        c.drawRoundRect(cx-r,cy-r*0.7f,cx+r,cy+r*0.7f,r*0.35f,r*0.35f,designPaint);
        designPaint.setColor(tileColor!=0?tileColor:accent);
        for(int i=-1;i<=1;i++) c.drawCircle(cx+i*r*0.55f,cy,r*0.12f,designPaint);
    }
    // ---------- WEATHER ----------
    private void drawDesignWeather(Canvas c) {
        float cx=getWidth()/2f, cy=getHeight()*0.36f;
        String temp=weatherTemp.isEmpty()?"—":weatherTemp;
        String cond=weatherCond.isEmpty()?"暂无":weatherCond;
        if(sz==SZ_SMALL){
            drawWxIcon(c,cx,cy,Math.min(getWidth(),getHeight())*0.22f,1f,weatherIcon);
            digitPaint.setTextSize(15*dens); digitPaint.setTextAlign(Paint.Align.CENTER);
            digitPaint.setColor(pixelSkin ? 0xFF22E1FF : (candySkin ? candyInk : (whiteBase ? 0xFF0B7A79 : 0xFFFFFFFF)));
            c.drawText(temp,cx,getHeight()*0.82f,digitPaint); digitPaint.setTextAlign(Paint.Align.LEFT);
        }else if(sz==SZ_MEDIUM){
            drawWxIcon(c,cx,cy,getHeight()*0.14f,1f,weatherIcon);
            digitPaint.setTextSize(26*dens); digitPaint.setTextAlign(Paint.Align.CENTER);
            digitPaint.setColor(pixelSkin ? 0xFF22E1FF : (candySkin ? candyInk : (whiteBase ? 0xFF0B7A79 : 0xFFFFFFFF)));
            c.drawText(temp,cx,getHeight()*0.72f,digitPaint);
            infoPaint.setTextSize(13*dens); infoPaint.setTextAlign(Paint.Align.CENTER);
            c.drawText(cond,cx,getHeight()*0.84f,infoPaint);
            digitPaint.setTextAlign(Paint.Align.LEFT); infoPaint.setTextAlign(Paint.Align.LEFT);
        }else{
            drawWxIcon(c,getWidth()*0.28f,cy,getHeight()*0.13f,1f,weatherIcon);
            infoPaint.setTextSize(16*dens);
            c.drawText(cond,getWidth()*0.16f,getHeight()*0.62f,infoPaint);
            digitPaint.setTextSize(52*dens); digitPaint.setTextAlign(Paint.Align.RIGHT);
            digitPaint.setColor(pixelSkin ? 0xFF22E1FF : (candySkin ? candyInk : (whiteBase ? 0xFF0B7A79 : 0xFFFFFFFF)));
            c.drawText(temp,getWidth()*0.9f,getHeight()*0.5f,digitPaint);
            digitPaint.setTextAlign(Paint.Align.LEFT);
            // 温度曲线
            for(int i=0;i<7;i++){
                float h=getHeight()*(0.05f+0.1f*(0.5f+0.5f*(float)Math.sin(designPhase*Math.PI*2+i*0.8f)));
                designPaint.setStyle(Paint.Style.FILL); designPaint.setColor(sk(0x99FFFFFF));
                c.drawRect(getWidth()*(0.55f+i*0.05f),getHeight()*0.78f-h,getWidth()*(0.55f+i*0.05f)+6*dens,getHeight()*0.78f,designPaint);
            }
            infoPaint.setTextSize(12*dens); infoPaint.setAlpha(200);
            c.drawText(weatherAir.isEmpty()?"空气 —":"空气 "+weatherAir,getWidth()*0.08f,getHeight()*0.9f,infoPaint);
            infoPaint.setAlpha(255);
        }
    }

    /** 天气磁贴背面：城市、当前温度、今日/明日高低温、观测时间。 */
    private void drawDesignWeatherBack(Canvas c) {
        float W = getWidth(), H = getHeight();
        float e = cbEase(cbProgress);
        String city = wbCity.isEmpty() ? "当前位置" : wbCity;
        String temp = weatherTemp.isEmpty() ? "—" : weatherTemp;
        String cond = weatherCond.isEmpty() ? "暂无" : weatherCond;
        String air = weatherAir.isEmpty() ? "—" : weatherAir;
        String t1 = wxRange(wbHigh, wbLow);
        String t2 = wxRange(wbHigh2, wbLow2);
        String updated = wbUpdated.isEmpty() ? "" : wbUpdated + " 更新";

        cbSmall.setTypeface(Typeface.DEFAULT);
        cbSmall.setColor(sk(0xFFFFFFFF));
        cbSmall.setTextAlign(Paint.Align.LEFT);

        if (sz == SZ_SMALL) {
            cbSmall.setTextSize(H * 0.085f);
            cbSmall.setAlpha((int) (235 * e));
            c.drawText(city, W * 0.08f, H * 0.20f, cbSmall);
            drawWxIcon(c, W * 0.5f, H * 0.44f, H * 0.16f, e, weatherIcon);
            cbBig.setTypeface(Typeface.DEFAULT);
            cbBig.setTextAlign(Paint.Align.CENTER);
            cbBig.setTextSize(H * 0.22f);
            cbBig.setColor(pixelSkin ? 0xFF22E1FF : (candySkin ? candyInk : (whiteBase ? 0xFF0B7A79 : 0xFFFFFFFF)));
            cbBig.setAlpha((int) (255 * e));
            c.drawText(temp, W * 0.5f, H * 0.82f, cbBig);
            cbSmall.setTextAlign(Paint.Align.LEFT);
            return;
        }

        // 顶部：地点 + 观测时间
        cbSmall.setTextSize(H * 0.070f);
        cbSmall.setAlpha((int) (230 * e));
        c.drawText(city, W * 0.060f, H * 0.155f, cbSmall);
        if (!updated.isEmpty()) {
            cbSmall.setTextAlign(Paint.Align.RIGHT);
            cbSmall.setTextSize(H * 0.044f);
            cbSmall.setAlpha((int) (115 * e));
            c.drawText(updated, W * 0.945f, H * 0.150f, cbSmall);
            cbSmall.setTextAlign(Paint.Align.LEFT);
        }

        if (sz == SZ_MEDIUM) {
            drawWxIcon(c, W * 0.5f, H * 0.34f, H * 0.095f, e, weatherIcon);
            cbBig.setTypeface(Typeface.DEFAULT);
            cbBig.setTextAlign(Paint.Align.CENTER);
            cbBig.setTextSize(H * 0.270f);
            cbBig.setColor(pixelSkin ? 0xFF22E1FF : (candySkin ? candyInk : (whiteBase ? 0xFF0B7A79 : 0xFFFFFFFF)));
            cbBig.setAlpha((int) (255 * e));
            c.drawText(temp, W * 0.5f, H * 0.60f, cbBig);
            cbSmall.setTextAlign(Paint.Align.CENTER);
            cbSmall.setTextSize(H * 0.060f);
            cbSmall.setAlpha((int) (210 * e));
            c.drawText(cond + " · 空气 " + air, W * 0.5f, H * 0.705f, cbSmall);
            cbSmall.setTextSize(H * 0.047f);
            cbSmall.setAlpha((int) (170 * e));
            c.drawText("今日 " + t1 + "   明日 " + t2, W * 0.5f, H * 0.82f, cbSmall);
            cbSmall.setTextAlign(Paint.Align.LEFT);
            return;
        }

        // 宽磁贴：左侧当前天气，右侧两日预报
        float leftX = W * 0.185f;
        drawWxIcon(c, leftX, H * 0.30f, H * 0.105f, e, weatherIcon);
        cbBig.setTypeface(Typeface.DEFAULT);
        cbBig.setTextAlign(Paint.Align.CENTER);
        cbBig.setTextSize(H * 0.285f);
        cbBig.setColor(pixelSkin ? 0xFF22E1FF : (candySkin ? candyInk : (whiteBase ? 0xFF0B7A79 : 0xFFFFFFFF)));
        cbBig.setAlpha((int) (255 * e));
        c.drawText(temp, leftX, H * 0.655f, cbBig);
        cbSmall.setTextAlign(Paint.Align.CENTER);
        cbSmall.setTextSize(H * 0.065f);
        cbSmall.setAlpha((int) (210 * e));
        c.drawText(cond, leftX, H * 0.765f, cbSmall);
        cbSmall.setTextSize(H * 0.048f);
        cbSmall.setAlpha((int) (145 * e));
        c.drawText("空气 " + air, leftX, H * 0.865f, cbSmall);

        // 分隔线
        cbPaint.setStyle(Paint.Style.FILL);
        cbPaint.setColor(whiteBase ? 0xFF0F8F8E : 0xFFFFFFFF);
        cbPaint.setAlpha((int) (24 * e));
        c.drawRect(W * 0.455f, H * 0.235f, W * 0.455f + dens, H * 0.845f, cbPaint);

        float fx = W * 0.525f;
        cbSmall.setTextAlign(Paint.Align.LEFT);
        cbSmall.setTextSize(H * 0.052f);
        cbSmall.setAlpha((int) (155 * e));
        c.drawText("今日", fx, H * 0.265f, cbSmall);
        cbBig.setTypeface(Typeface.DEFAULT);
        cbBig.setTextAlign(Paint.Align.LEFT);
        cbBig.setTextSize(H * 0.135f);
        cbBig.setColor(pixelSkin ? 0xFF22E1FF : (candySkin ? candyInk : (whiteBase ? 0xFF0B7A79 : 0xFFFFFFFF)));
        cbBig.setAlpha((int) (255 * e));
        c.drawText(t1, fx, H * 0.415f, cbBig);
        cbSmall.setTextSize(H * 0.038f);
        cbSmall.setAlpha((int) (100 * e));
        c.drawText("最高 / 最低", fx, H * 0.455f, cbSmall);

        cbSmall.setTextSize(H * 0.052f);
        cbSmall.setAlpha((int) (155 * e));
        c.drawText("明日", fx, H * 0.625f, cbSmall);
        cbBig.setTextSize(H * 0.120f);
        cbBig.setAlpha((int) (255 * e));
        c.drawText(t2, fx, H * 0.755f, cbBig);
        cbSmall.setTextSize(H * 0.038f);
        cbSmall.setAlpha((int) (100 * e));
        c.drawText("最高 / 最低", fx, H * 0.795f, cbSmall);

        cbSmall.setTextAlign(Paint.Align.LEFT);
        cbBig.setTextAlign(Paint.Align.LEFT);
    }

    private String wxRange(String high, String low) {
        String h = high == null || high.isEmpty() ? "—" : high + "°";
        String l = low == null || low.isEmpty() ? "—" : low + "°";
        return h + " / " + l;
    }
    private void drawSun(Canvas c,float cx,float cy,float r){
        c.save(); c.translate(cx,cy); c.rotate(designPhase*360f);
        designPaint.setStyle(Paint.Style.FILL); designPaint.setColor(sk(Color.WHITE));
        c.drawCircle(0,0,r*0.55f,designPaint);
        for(int i=0;i<8;i++){
            c.save(); c.rotate(i*45f);
            c.drawRect(-1.5f*dens, -r, 1.5f*dens, -r*0.75f, designPaint);
            c.restore();
        }
        c.restore();
    }
    // ---------- GALLERY ----------
    private void drawDesignGallery(Canvas c) {
        if(galleryPics==null||galleryPics.length==0){
            // 没有权限也没有内置缩略图时，至少画一个相冊图标，别让整块空白
            designPaint.setStyle(Paint.Style.FILL);
            designPaint.setColor(sk(0x33FFFFFF));
            c.drawRect(0,0,getWidth(),getHeight(),designPaint);
            designPaint.setColor(sk(0xCCFFFFFF));
            float p=Math.min(getWidth(),getHeight())*0.2f;
            android.graphics.RectF f=new android.graphics.RectF(p,p,getWidth()-p,getHeight()-p);
            designPaint.setStyle(Paint.Style.STROKE);
            designPaint.setStrokeWidth(2*dens);
            c.drawRoundRect(f,6*dens,6*dens,designPaint);
            designPaint.setStyle(Paint.Style.FILL);
            c.drawCircle(getWidth()*0.34f,getHeight()*0.32f,
                    Math.min(getWidth(),getHeight())*0.07f,designPaint);
            android.graphics.Path m=new android.graphics.Path();
            m.moveTo(f.left+4*dens,f.bottom-4*dens);
            m.lineTo(getWidth()*0.45f,getHeight()*0.52f);
            m.lineTo(getWidth()*0.6f,getHeight()*0.7f);
            m.lineTo(getWidth()*0.74f,getHeight()*0.58f);
            m.lineTo(f.right-4*dens,f.bottom-4*dens);
            m.close();
            c.drawPath(m,designPaint);
            return;
        }
        if(sz==SZ_SMALL){
            drawCoverImg(c,galleryPics[0],0,0,getWidth(),getHeight());
        }else if(sz==SZ_MEDIUM){
            int n=Math.min(4,galleryPics.length);
            float cw=getWidth()/2f,ch=getHeight()/2f;
            for(int i=0;i<n;i++) drawCoverImg(c,galleryPics[i],(i%2)*cw,(i/2)*ch,cw-2*dens,ch-2*dens);
        }else{
            drawCoverImg(c,galleryPics[0],0,0,getWidth()*0.62f,getHeight());
            int n=Math.min(4,galleryPics.length);
            for(int i=1;i<n;i++){
                float sh=getHeight()/3f;
                drawCoverImg(c,galleryPics[i],getWidth()*0.64f,(i-1)*sh,getWidth()*0.36f,sh-2*dens);
            }
        }
    }
    private void drawCoverImg(Canvas c,Bitmap b,float x,float y,float w,float h){
        if(b==null||b.isRecycled())return;
        float s=Math.max(w/b.getWidth(),h/b.getHeight());
        float bw=b.getWidth()*s,bh=b.getHeight()*s;
        srcRect.set(0,0,b.getWidth(),b.getHeight());
        dstRect.set(x+(w-bw)/2,y+(h-bh)/2,x+(w+bw)/2,y+(h+bh)/2);
        c.drawBitmap(b,srcRect,dstRect,iconPaint);
    }
    // ---------- CAMERA ----------
    private void drawDesignCamera(Canvas c) {
        float cx=getWidth()/2f, cy=getHeight()/2f;
        if(sz==SZ_SMALL){
            drawCamGlyph(c,cx,cy,Math.min(getWidth(),getHeight())*0.2f);
        }else if(sz==SZ_MEDIUM){
            drawCamGlyph(c,cx,getHeight()*0.38f,getHeight()*0.13f);
            designPaint.setStyle(Paint.Style.STROKE); designPaint.setColor(sk(Color.WHITE)); designPaint.setStrokeWidth(2.5f*dens);
            c.drawCircle(cx,getHeight()*0.74f,getHeight()*0.08f,designPaint);
        }else{
            // 取景框四角
            float l=getWidth()*0.12f,t=getHeight()*0.16f,r=getWidth()*0.88f,b=getHeight()*0.80f;
            designPaint.setStyle(Paint.Style.STROKE); designPaint.setColor(sk(0xAAFFFFFF)); designPaint.setStrokeWidth(2.5f*dens);
            float cl=getWidth()*0.08f;
            c.drawLine(l,t,l+cl,t,designPaint); c.drawLine(l,t,l,t+cl,designPaint);
            c.drawLine(r,t,r-cl,t,designPaint); c.drawLine(r,t,r,t+cl,designPaint);
            c.drawLine(l,b,l+cl,b,designPaint); c.drawLine(l,b,l,b-cl,designPaint);
            c.drawLine(r,b,r-cl,b,designPaint); c.drawLine(r,b,r,b-cl,designPaint);
            // 镜头
            drawCamGlyph(c,(l+r)/2,(t+b)/2,getHeight()*0.12f);
            // 对焦框（随 phase 移动）
            float fx=(l+r)/2+(float)Math.sin(designPhase*Math.PI*2)*getWidth()*0.12f;
            float fy=(t+b)/2+(float)Math.cos(designPhase*Math.PI*2)*getHeight()*0.1f;
            designPaint.setColor(sk(Color.WHITE));
            c.drawRect(fx-18*dens,fy-18*dens,fx+18*dens,fy+18*dens,designPaint);
            // 快门
            designPaint.setStyle(Paint.Style.FILL); designPaint.setColor(sk(Color.WHITE));
            c.drawCircle((l+r)/2,getHeight()*0.9f,14*dens,designPaint);
        }
    }
    private void drawCamGlyph(Canvas c,float cx,float cy,float r){
        designPaint.setStyle(Paint.Style.STROKE); designPaint.setColor(sk(Color.WHITE)); designPaint.setStrokeWidth(2.5f*dens);
        c.drawRoundRect(cx-r,cy-r*0.7f,cx+r,cy+r*0.7f,r*0.25f,r*0.25f,designPaint);
        designPaint.setStyle(Paint.Style.FILL); c.drawCircle(cx,cy,r*0.35f,designPaint);
    }

    /** 名称 + 数据信息层 */
    private void drawInfoLayer(Canvas c) {
        if (infoName.isEmpty() && infoData.isEmpty()) return;
        infoPaint.setColor(infoInk);
        infoPaint.setAlpha(235);
        float pad = (sz == SZ_SMALL ? 4 : sz == SZ_WIDE ? 12 : 8) * dens;
        infoPaint.setTextSize((sz == SZ_SMALL ? 9 : sz == SZ_WIDE ? 15 : 11) * dens);
        if (!infoName.isEmpty()) c.drawText(infoName, pad, pad + infoPaint.getTextSize(), infoPaint);
        if (!infoData.isEmpty()) {
            float w = infoPaint.measureText(infoData);
            c.drawText(infoData, getWidth() - pad - w, getHeight() - pad, infoPaint);
        }
    }

    /**
     * 彩虹全息（无银边）：图标按 cover 铺满圆角卡面，再叠虹彩箔（SCREEN）。
     * 只给 1×1 / 2×2 应用磁贴；4×2 暂不走，避免宽幅把卡面拉成椭圆。
     */
    private void drawHoloTile(Canvas c) {
        int vw = getWidth(), vh = getHeight();
        if (vw <= 0 || vh <= 0 || sHoloFoil == null) {
            drawCover(c);
            return;
        }
        holoCard.set(0, 0, vw, vh);
        float radius = Math.min(vw, vh) * HOLO_RADIUS_RATIO;

        // 无边框：图标和外层圆角完全对齐，不画银边，也不留内框
        holoClip.reset();
        holoClip.addRoundRect(holoCard, radius, radius, Path.Direction.CW);
        c.save();
        c.clipPath(holoClip);
        drawHoloCover(c);
        c.drawBitmap(sHoloFoil, null, holoCard, holoFoilPaint);
        c.restore();
    }

    /** 与 drawCover 同一套 cover 逻辑，但虹彩模式可裁掉底部 miHoYo 条 */
    private void drawHoloCover(Canvas c) {
        int vw = getWidth(), vh = getHeight();
        float iw = icon.getWidth(), ih = icon.getHeight();
        if (iw <= 0 || ih <= 0) return;
        if (iconBounds != null && iconBounds.width() > 2 && iconBounds.height() > 2) {
            srcRectF.set(iconBounds);
        } else {
            srcRectF.set(0, 0, iw, ih);
        }
        float sw = srcRectF.width(), sh = srcRectF.height();
        if (sw <= 0 || sh <= 0) return;
        if (holoBottomCrop > 0f) {
            srcRectF.bottom = srcRectF.top + sh * (1f - holoBottomCrop);
            sh = srcRectF.height();
        }
        float scale = Math.max(vw / sw, vh / sh) * 1.02f;
        float w = sw * scale, h = sh * scale;
        float left = (vw - w) / 2f;
        float top = (vh - h) / 2f;
        if (h > vh) top = -(h - vh) * 0.35f;
        dstRect.set(left, top, left + w, top + h);
        srcRect.set((int) srcRectF.left, (int) srcRectF.top,
                (int) srcRectF.right, (int) srcRectF.bottom);
        c.drawBitmap(icon, srcRect, dstRect, iconPaint);
    }

    /**
     * 符号型（设置/计算器/相册…）：不铺满，居中 contain + 图标边缘色当底。
     * 回到 WP 的图标式磁贴，避免把留白多的主体裁出包围盒后放大到糊。
     */
    private void drawContain(Canvas c) {
        float sw = icon.getWidth(), sh = icon.getHeight();
        if (sw <= 0 || sh <= 0) return;
        Rect src = (iconBounds != null && iconBounds.width() > 2 && iconBounds.height() > 2)
                ? iconBounds : new Rect(0, 0, icon.getWidth(), icon.getHeight());
        sw = src.width();
        sh = src.height();
        float max = Math.min(getWidth(), getHeight()) * (sz == SZ_SMALL ? 0.72f : 0.62f);
        float s = Math.min(max / sw, max / sh);
        float w = sw * s, h = sh * s;
        float l = (getWidth() - w) / 2f;
        float t = (getHeight() - h) / 2f;
        dstRect.set(l, t, l + w, t + h);
        c.drawBitmap(icon, src, dstRect, iconPaint);
    }

    /** 宽磁贴：模糊铺满当底，完整图标居中——不然 2:1 的比例只能裁出一只眼睛 */
    private void drawWideTile(Canvas c) {
        Bitmap bg = blurOf(icon);
        dstRect.set(0, 0, getWidth(), getHeight());
        c.drawBitmap(bg, null, dstRect, iconPaint);
        c.drawRect(0, 0, getWidth(), getHeight(), veilPaint);

        float ih = getHeight() * 0.62f;
        float iw = ih * (icon.getWidth() / (float) icon.getHeight());
        float l = (getWidth() - iw) / 2f;
        float t = (getHeight() - ih) / 2f;
        dstRect.set(l, t, l + iw, t + ih);
        c.drawBitmap(icon, iconBounds, dstRect, iconPaint);
    }

    /** 正方磁贴铺满（cover 裁切）；带字型裁掉源图下缘 14% 去水印 */
    private void drawCover(Canvas c) {
        float vw = getWidth(), vh = getHeight();
        float iw = icon.getWidth(), ih = icon.getHeight();
        if (iw <= 0 || ih <= 0) return;

        if (iconBounds != null && iconBounds.width() > 2 && iconBounds.height() > 2) {
            srcRectF.set(iconBounds);
        } else {
            srcRectF.set(0, 0, iw, ih);
        }
        float sw = srcRectF.width(), sh = srcRectF.height();
        if (sw <= 0 || sh <= 0) return;

        // 带字型：水印实际压在图标底部约 7~10%（真机量过），6% 安全边盖不住。
        // 直接裁掉源图下缘 14% 再满铺——水印消失，且不像填底色条那样留一道纯色带。
        if (iconStyle == ICON_LETTER) {
            srcRectF.bottom = srcRectF.top + sh * 0.86f;
            sh = srcRectF.height();
        }

        // cover 铺满；裁切重心偏上 35%，别把脸/logo 主体切掉
        float s = Math.max(vw / sw, vh / sh) * 1.02f;
        float w = sw * s, h = sh * s;
        float left = (vw - w) / 2f;
        float top = (vh - h) / 2f;
        if (h > vh) top = -(h - vh) * 0.35f;
        dstRect.set(left, top, left + w, top + h);
        srcRect.set((int) srcRectF.left, (int) srcRectF.top,
                (int) srcRectF.right, (int) srcRectF.bottom);
        c.drawBitmap(icon, srcRect, dstRect, iconPaint);
    }

    /** 动画 Drawable 满铺裁切（保持比例，center-crop） */
    private void drawAnimCover(Canvas c) {
        int iw = animDrawable.getIntrinsicWidth();
        int ih = animDrawable.getIntrinsicHeight();
        if (iw <= 0 || ih <= 0) { animDrawable.draw(c); return; }
        float vw = getWidth(), vh = getHeight();
        float s = Math.max(vw / iw, vh / ih) * 1.02f;
        int w = Math.round(iw * s), h = Math.round(ih * s);
        int left = Math.round((vw - w) / 2f);
        int top = Math.round((vh - h) / 2f);
        if (h > vh) top = -Math.round((h - vh) * 0.35f);   // 焦点偏上
        animRect.set(left, top, left + w, top + h);
        animDrawable.setBounds(animRect);
        animDrawable.draw(c);
    }

    private void buildScrim() {
        float h = getHeight();
        scrimPaint.setShader(new LinearGradient(0, h * 0.38f, 0, h,
                new int[]{0x00000000, 0x59000000, 0xC8000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
    }

    /** 右上角那把锁：锁定后变成强调色，一眼能看出来 */
    private void drawLockBadge(Canvas c) {
        float d = dens;
        float size = 22 * d;
        float right = getWidth() - 4 * d;
        float left = right - size;
        float top = 4 * d;
        lockBtn.set(left, top, right, top + size);

        lockBg.setColor(locked ? accent : 0xCC000000);
        c.drawRoundRect(lockBtn, 5 * d, 5 * d, lockBg);

        float cx = (left + right) / 2f;
        float bw = size * 0.40f;
        float bh = size * 0.30f;
        float bodyTop = top + size * 0.52f;

        lockFg.setColor(sk(0xFFFFFFFF));
        lockFg.setStyle(Paint.Style.FILL);
        lockFg.setStrokeWidth(1.7f * d);
        RectF body = new RectF(cx - bw / 2f, bodyTop, cx + bw / 2f, bodyTop + bh);
        c.drawRoundRect(body, 1.6f * d, 1.6f * d, lockFg);

        lockFg.setStyle(Paint.Style.STROKE);
        float r = bw * 0.62f;
        RectF arc = new RectF(cx - r, bodyTop - r * 1.25f, cx + r, bodyTop + r * 0.6f);
        c.drawArc(arc, 180f, locked ? 180f : 125f, false, lockFg);
        lockFg.setStyle(Paint.Style.FILL);
    }

    private void drawName(Canvas c) {
        float maxW = getWidth() - padL * 2;
        String text = (showBack && !backSmall.isEmpty()) ? backSmall : label;
        drawnName = TextUtils.ellipsize(text, namePaint, maxW, TextUtils.TruncateAt.END).toString();
        c.drawText(drawnName, padL, nameBaseline, namePaint);
    }

    /** 电量磁贴：深色玻璃底 + 环形电量表，充电时薄荷色并带闪电 */
    private void drawBattery(Canvas c) {
        float W = getWidth(), H = getHeight();
        if (W <= 0 || H <= 0) return;

        if (ronovaSkin) {
            battBgPaint.setShader(new android.graphics.LinearGradient(
                    0, 0, 0, H, 0xFF120A0E, 0xFF1A0D13, android.graphics.Shader.TileMode.CLAMP));
        } else if (candySkin) {
            battBgPaint.setShader(new android.graphics.LinearGradient(
                    0, 0, 0, H, 0xFFFFFFFF, 0xFFF5F7FB, android.graphics.Shader.TileMode.CLAMP));
        } else if (tileColor != 0 && !pixelSkin) {
            // 跟随浮窗里的背景色；只叠一层很淡的明暗，保住环表的层次
            c.drawColor(tileColor);
            battBgPaint.setShader(new android.graphics.LinearGradient(
                    0, 0, 0, H, 0x22FFFFFF, 0x55000000, android.graphics.Shader.TileMode.CLAMP));
        } else {
            battBgPaint.setShader(new android.graphics.LinearGradient(
                    0, 0, 0, H, lightSkin ? 0xFFF1F5F9 : (pixelSkin ? 0xFF1C1C36 : 0xFF232A36),
                    lightSkin ? 0xFFFFFFFF : (pixelSkin ? 0xFF151528 : 0xFF0C0F14), android.graphics.Shader.TileMode.CLAMP));
        }
        c.drawRect(0, 0, W, H, battBgPaint);
        battBgPaint.setShader(null);

        if (ronovaSkin) {
            battSmallPaint.setTextAlign(Paint.Align.LEFT);
            battSmallPaint.setTextSize(9f * dens);
            battSmallPaint.setColor(0xFFF24A6B);
            c.drawText("电 量", 14 * dens, 12 * dens + battSmallPaint.getTextSize(), battSmallPaint);
        }

        String raw = big == null ? "" : big.replace("%", "").trim();
        float pct = 0f;
        try { pct = Float.parseFloat(raw); } catch (Exception ignored) { Logs.once("TileView.java:6989", ignored); }
        pct = Math.max(0, Math.min(100, pct));
        boolean charging = small != null && small.contains("充");

        float cx = W / 2f;
        float cy = H * 0.44f;
        float r = Math.min(W, H) * 0.275f;
        float stroke = Math.max(5f * dens, r * 0.072f);

        battTrackPaint.setStrokeWidth(stroke);
        battTrackPaint.setColor(candySkin ? 0x242457F5 : sk(0xFF2C3340));
        c.drawCircle(cx, cy, r, battTrackPaint);

        int arcColor = ronovaSkin ? (charging ? 0xFFE8B44A : 0xFFF24A6B)
                : (charging ? 0xFF7BE495
                : (pct < 20 ? 0xFFFF6B6B : (pct < 50 ? 0xFFFFC15A : 0xFF8CB8FF)));
        battArcPaint.setStrokeWidth(stroke);
        battArcPaint.setColor(arcColor);
        c.drawArc(new RectF(cx - r, cy - r, cx + r, cy + r), -90f, pct * 3.6f, false, battArcPaint);

        if (pct > 0.6f) {
            double rad = Math.toRadians(-90 + pct * 3.6);
            battBoltPaint.setColor(arcColor);
            battBoltPaint.setStyle(Paint.Style.FILL);
            c.drawCircle(cx + r * (float) Math.cos(rad), cy + r * (float) Math.sin(rad),
                    stroke * 0.85f, battBoltPaint);
        }

        battPctPaint.setTextAlign(Paint.Align.CENTER);
        battPctPaint.setTextSize(r * 0.52f);
        battPctPaint.setColor(sk(0xFFFFFFFF));
        c.drawText(String.format(java.util.Locale.US, "%d%%", Math.round(pct)),
                cx, cy + battPctPaint.getTextSize() * 0.36f, battPctPaint);

        battSmallPaint.setTextAlign(Paint.Align.LEFT);
        battSmallPaint.setTextSize(Math.max(10f * dens, H * 0.052f));
        String st = charging ? "充电中" : (small == null || small.isEmpty() ? "电池" : small);
        float textW = battSmallPaint.measureText(st);
        float boltW = charging ? battSmallPaint.getTextSize() * 0.62f : 0f;
        float gap = charging ? battSmallPaint.getTextSize() * 0.22f : 0f;
        float startX = cx - (textW + boltW + gap) / 2f;
        float baseY = cy + r + battSmallPaint.getTextSize() * 1.55f;
        if (charging) {
            battBoltPaint.setColor(ronovaSkin ? 0xFFE8B44A : sk(0xFF7BE495));
            drawBolt(c, startX + boltW / 2f, baseY - battSmallPaint.getTextSize() * 0.34f,
                    battSmallPaint.getTextSize() * 0.95f);
            battSmallPaint.setColor(ronovaSkin ? 0xFFE8B44A : (candySkin ? candySub : sk(0xFF9FB4C8)));
            c.drawText(st, startX + boltW + gap, baseY, battSmallPaint);
        } else {
            battSmallPaint.setColor(pct < 20 ? 0xFFFF9A9A : (candySkin ? candySub : 0xFF9AA6B8));
            c.drawText(st, cx - textW / 2f, baseY, battSmallPaint);
        }
    }

    private void drawBolt(Canvas c, float cx, float cy, float size) {
        battBoltPath.reset();
        float s = size;
        battBoltPath.moveTo(cx + s * 0.10f, cy - s * 0.52f);
        battBoltPath.lineTo(cx - s * 0.34f, cy + s * 0.06f);
        battBoltPath.lineTo(cx - s * 0.02f, cy + s * 0.06f);
        battBoltPath.lineTo(cx - s * 0.14f, cy + s * 0.52f);
        battBoltPath.lineTo(cx + s * 0.34f, cy - s * 0.10f);
        battBoltPath.lineTo(cx + s * 0.02f, cy - s * 0.10f);
        battBoltPath.close();
        battBoltPaint.setStyle(Paint.Style.FILL);
        c.drawPath(battBoltPath, battBoltPaint);
    }

    private void drawStat(Canvas c) {        float maxW = getWidth() - padL * 2;
        String b = (showBack && !backBig.isEmpty()) ? backBig : big;
        String sSrc = (showBack && !backSmall.isEmpty()) ? backSmall : small;
        while (bigPaint.measureText(b) > maxW && b.length() > 1) {
            b = b.substring(0, b.length() - 1);
        }

        float bigBase, smallBase;
        if (sz == SZ_WIDE) {
            // 宽磁贴：内容垂直居中，否则上半屏一大片空
            bigBase = getHeight() * 0.5f + bigPaint.getTextSize() * 0.34f;
            smallBase = bigBase + smallPaint.getTextSize() * 1.45f;
        } else {
            bigBase = nameBaseline - namePaint.getTextSize() * 1.1f;
            smallBase = nameBaseline;
        }
        if (pixelSkin) bigPaint.setColor(0xFF22E1FF);
        else if (candySkin) bigPaint.setColor(candyInk);
        else if (whiteBase) bigPaint.setColor(0xFF0B7A79);
        c.drawText(b, padL, bigBase, bigPaint);
        if (whiteBase) bigPaint.setColor(0xFF0F172A);
        if (whiteBase) smallPaint.setColor(0xFF55657D);

        String s = TextUtils.ellipsize(sSrc, smallPaint, maxW, TextUtils.TruncateAt.END).toString();
        c.drawText(s, padL, smallBase, smallPaint);
    }

    /**
     * VPN 磁贴：中心钥匙孔 + 外圈光环。
     * 未连接：钥匙孔和细环都是暗色，不发光。
     * 已连接：钥匙孔变亮，外圈是七色渐变并向外发光。
     */
    private void drawVpn(Canvas c) {
        float W = getWidth(), H = getHeight();
        if (W <= 0 || H <= 0) return;
        boolean small = sz == SZ_SMALL;
        boolean wide = sz == SZ_WIDE;
        boolean light = whiteBase;

        int ink = light ? 0xFF101C2C : 0xFFF3F7FF;
        int sub = light ? 0xFF5C7186 : 0x99DCE7F5;
        int accent = light ? 0xFF0B9B73 : 0xFF67E8B9;

        vpnBgPaint.setShader(null);
        vpnBgPaint.setColor(light ? 0xFFF2F6FA : 0xFF1B2533);
        if (ronovaSkin) {
            ink = RN_PEARL;
            sub = RN_DIM2;
            accent = 0xFFFF9AA6;
            vpnBgPaint.setShader(null);
            vpnBgPaint.setColor(Color.TRANSPARENT);   // v7 玻璃底已铺好，不再盖深底
        }
        if (moonSkin) {
            ink = 0xFFEAF3FF;
            sub = 0xFF9FC3EE;
            accent = 0xFF8FC8FF;
            vpnBgPaint.setShader(null);
            vpnBgPaint.setColor(Color.TRANSPARENT);
        }
        if (!ronovaSkin && !moonSkin) c.drawRect(0, 0, W, H, vpnBgPaint);
        vpnBgPaint.setShader(null);

        float cx, cy, ringD;
        if (wide) {
            cx = W * 0.25f;
            cy = H * 0.5f;
            ringD = Math.min(H * 0.64f, W * 0.26f);
        } else {
            cx = W * 0.5f;
            cy = small ? H * 0.42f : H * 0.40f;
            ringD = Math.min(W, H) * 0.54f;
        }
        float ringR = ringD * 0.5f;
        float ringStroke = Math.max(1.8f * dens, ringR * 0.055f);

        if (vpnConnected) {
            if (ronovaSkin || moonSkin) {
                int ring = moonSkin ? 0xFF8FC8FF : 0xFFFF5C72;
                int inner = moonSkin ? 0xFFDCEBFF : 0xFFFFF1EC;
                int conn = moonSkin ? 0xFFBFE0FF : 0xFFFF9AA6;
                vpnRingPaint.setShader(null);
                vpnRingPaint.setStyle(Paint.Style.STROKE);
                vpnRingPaint.setStrokeWidth(ringStroke);
                vpnRingPaint.setColor(ring);
                vpnRingPaint.setShadowLayer(9f * dens, 0, 0, moonSkin ? 0x887FB8F0 : 0x88FF5C72);
                c.drawCircle(cx, cy, ringR, vpnRingPaint);
                vpnRingPaint.clearShadowLayer();
                vpnRingPaint.setStrokeWidth(Math.max(1f, ringStroke * 0.25f));
                vpnRingPaint.setColor(0x99DCEBFF);
                c.drawCircle(cx, cy, ringR * 0.80f, vpnRingPaint);
                drawVpnConnector(c, cx, cy, ringD * 0.48f, true, inner, conn);
            } else {
                drawVpnRainbowRing(c, cx, cy, ringR, ringStroke);
                drawVpnConnector(c, cx, cy, ringD * 0.48f, true,
                        light ? 0xFF063D2D : 0xFFF1FFF9,
                        light ? 0xFF0B9B73 : 0xFF67E8B9);
            }
        } else {
            vpnRingPaint.setShader(null);
            vpnRingPaint.setStyle(Paint.Style.STROKE);
            vpnRingPaint.setStrokeWidth(ringStroke * 0.72f);
            vpnRingPaint.setColor(light ? 0x220F172A : 0x2BFFFFFF);
            c.drawCircle(cx, cy, ringR, vpnRingPaint);
            drawVpnConnector(c, cx, cy, ringD * 0.48f, false,
                    light ? 0xFF94A3B8 : 0xFF7C8C9F,
                    light ? 0xFF94A3B8 : 0xFF8A9AAD);
        }

        String name = vpnNode.isEmpty() ? "余白 VPN" : vpnNode;
        if (name == null || name.trim().isEmpty()) name = "余白 VPN";

        if (small) {
            vpnCapPaint.setTextAlign(Paint.Align.CENTER);
            vpnCapPaint.setTypeface(Typeface.DEFAULT_BOLD);
            vpnCapPaint.setTextSize(11f * dens);
            vpnCapPaint.setLetterSpacing(0.04f);
            vpnCapPaint.setColor(vpnConnected ? accent : sub);
            c.drawText("VPN", W * 0.5f, H - 7.5f * dens, vpnCapPaint);
            return;
        }

        vpnCapPaint.setTextAlign(Paint.Align.LEFT);
        vpnCapPaint.setTypeface(Typeface.DEFAULT_BOLD);
        vpnCapPaint.setTextSize(9.2f * dens);
        vpnCapPaint.setLetterSpacing(0.08f);
        vpnCapPaint.setColor(light ? 0xFF64748B : 0xFF8FA2B8);
        c.drawText("VPN", padL, padT + vpnCapPaint.getTextSize() * 0.9f, vpnCapPaint);

        vpnLabelPaint.setTypeface(Typeface.DEFAULT_BOLD);
        vpnStatusPaint.setTypeface(Typeface.DEFAULT);
        vpnLabelPaint.setColor(ink);
        vpnStatusPaint.setColor(vpnConnected ? accent : sub);

        if (wide) {
            float textLeft = W * 0.43f;
            float maxTextW = W - textLeft - 12f * dens;
            vpnLabelPaint.setTextAlign(Paint.Align.LEFT);
            vpnStatusPaint.setTextAlign(Paint.Align.LEFT);
            vpnLabelPaint.setTextSize(18f * dens);
            vpnStatusPaint.setTextSize(11f * dens);
            String n = TextUtils.ellipsize(name, vpnLabelPaint, maxTextW,
                    TextUtils.TruncateAt.END).toString();
            c.drawText(n, textLeft, H * 0.49f, vpnLabelPaint);
            c.drawText(vpnConnected ? "已连接" : "未连接", textLeft, H * 0.64f, vpnStatusPaint);
            vpnStatusPaint.setTextSize(9.5f * dens);
            vpnStatusPaint.setColor(light ? 0xFF7A8CA0 : 0xFF7E8FA4);
            c.drawText("点按" + (vpnConnected ? "断开" : "连接"), textLeft, H * 0.76f, vpnStatusPaint);
        } else {
            float maxTextW = W - 14f * dens;
            vpnLabelPaint.setTextAlign(Paint.Align.CENTER);
            vpnStatusPaint.setTextAlign(Paint.Align.CENTER);
            vpnLabelPaint.setTextSize(13f * dens);
            vpnStatusPaint.setTextSize(10f * dens);
            String n = TextUtils.ellipsize(name, vpnLabelPaint, maxTextW,
                    TextUtils.TruncateAt.END).toString();
            c.drawText(n, W * 0.5f, H - 25f * dens, vpnLabelPaint);
            c.drawText(vpnConnected ? "已连接 · 点按断开" : "未连接 · 点按连接",
                    W * 0.5f, H - 10f * dens, vpnStatusPaint);
        }
    }

    /** 已连接时的七色渐变光环：一圈清晰色环 + 两层模糊外发光 */
    private void drawVpnRainbowRing(Canvas c, float cx, float cy, float radius, float stroke) {
        int[] colors = {
                0xFFFF4D5E, 0xFFFF9F43, 0xFFFFE45E, 0xFF6EE7A8,
                0xFF4FD8E8, 0xFF6D8BFF, 0xFFB47CFF, 0xFFFF4D5E
        };
        float[] positions = {0f, 0.14f, 0.28f, 0.42f, 0.57f, 0.71f, 0.85f, 1f};
        android.graphics.SweepGradient shader =
                new android.graphics.SweepGradient(cx, cy, colors, positions);

        vpnGlowPaint.setShader(shader);
        vpnGlowPaint.setStyle(Paint.Style.STROKE);
        vpnGlowPaint.setStrokeCap(Paint.Cap.BUTT);
        vpnGlowPaint.setMaskFilter(new android.graphics.BlurMaskFilter(
                stroke * 4.2f, android.graphics.BlurMaskFilter.Blur.NORMAL));
        vpnGlowPaint.setStrokeWidth(stroke * 8f);
        vpnGlowPaint.setAlpha(72);
        c.drawCircle(cx, cy, radius, vpnGlowPaint);

        vpnGlowPaint.setStrokeWidth(stroke * 3.4f);
        vpnGlowPaint.setAlpha(128);
        c.drawCircle(cx, cy, radius, vpnGlowPaint);

        vpnRingPaint.setShader(shader);
        vpnRingPaint.setStyle(Paint.Style.STROKE);
        vpnRingPaint.setStrokeCap(Paint.Cap.BUTT);
        vpnRingPaint.setStrokeWidth(stroke);
        vpnRingPaint.setMaskFilter(null);
        vpnRingPaint.setAlpha(255);
        c.drawCircle(cx, cy, radius, vpnRingPaint);

        vpnRingPaint.setShader(null);
        vpnGlowPaint.setShader(null);
        vpnGlowPaint.setMaskFilter(null);
    }

    /**
     * 两个接口互相接合：左边是带三根插针的插头，右边是带插槽的接口。
     * 未连接时左右分开；连接时两个外壳在中心贴合，插针进入右侧接口。
     */
    private void drawVpnConnector(Canvas c, float cx, float cy, float size,
                                  boolean joined, int bodyColor, int pinColor) {
        float h = size * 0.56f;
        float gap = joined ? 0f : size * 0.18f;
        float bodyW = (size - gap) * 0.42f;
        float bodyH = h * 0.76f;
        float leftRight = cx - gap * 0.5f;
        float rightLeft = cx + gap * 0.5f;
        float radius = bodyH * 0.22f;

        vpnKeyPaint.setStyle(Paint.Style.FILL);
        vpnKeyPaint.setColor(bodyColor);
        c.drawRoundRect(new RectF(leftRight - bodyW, cy - bodyH * 0.5f,
                leftRight, cy + bodyH * 0.5f), radius, radius, vpnKeyPaint);
        c.drawRoundRect(new RectF(rightLeft, cy - bodyH * 0.5f,
                rightLeft + bodyW, cy + bodyH * 0.5f), radius, radius, vpnKeyPaint);

        // 右侧接口面的暗色插槽，未连接时能看出它是一个“母口”
        if (!joined) {
            vpnBgPaint.setShader(null);
            vpnBgPaint.setColor(whiteBase ? 0xFFF2F6FA : 0xFF1B2533);
            float socketW = bodyW * 0.20f;
            c.drawRoundRect(new RectF(rightLeft - socketW * 0.35f,
                    cy - bodyH * 0.34f,
                    rightLeft + socketW, cy + bodyH * 0.34f),
                    socketW * 0.35f, socketW * 0.35f, vpnBgPaint);
        }

        // 三根插针：连接时穿过中缝进入右侧接口，未连接时停在缝隙里
        if (joined) {
            vpnBgPaint.setShader(null);
            vpnBgPaint.setColor(whiteBase ? 0x1A0F172A : 0x33000000);
            c.drawRect(cx - Math.max(0.8f * dens, 1f), cy - bodyH * 0.5f,
                    cx + Math.max(0.8f * dens, 1f), cy + bodyH * 0.5f, vpnBgPaint);
        }

        float pinH = Math.max(1.4f * dens, bodyH * 0.12f);
        float pinStart = leftRight - bodyW * 0.06f;
        float pinEnd = joined ? cx + bodyW * 0.22f : cx - gap * 0.5f;
        vpnKeyPaint.setColor(pinColor);
        for (int i = -1; i <= 1; i++) {
            float py = cy + i * bodyH * 0.27f;
            c.drawRoundRect(new RectF(pinStart, py - pinH * 0.5f,
                    pinEnd, py + pinH * 0.5f), pinH * 0.5f, pinH * 0.5f, vpnKeyPaint);
        }
    }

    private void drawPlus(Canvas c) {
        float d = getResources().getDisplayMetrics().density;
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float r = 16 * d;
        c.drawLine(cx - r, cy, cx + r, cy, linePaint);
        c.drawLine(cx, cy - r, cx, cy + r, linePaint);
    }

    @Override
    public void setPressed(boolean pressed) {
        super.setPressed(pressed);
        invalidate();
    }

    // ================= 空月之歌 · MOON =================
    /**
     * 「空月之歌」皮肤磁贴绘制：深靛星夜玻璃底、冰蓝满月、银白星轨与四芒星。
     * 参照 ys.mihoyo.com/moon 概念站主视觉：月轮、倾斜椭圆轨道、极细银蓝线、衬线标题与留白。
     */
    static final class MoonArt {
        private static final int ICE = 0xFFEAF3FF;
        private static final int MIST = 0xFF9FC3EE;
        private static final int DIM = 0xFF7FA3D4;
        private static final int BLUE = 0xFF7FB8F0;
        private static final int DEEP = 0xFF07102A;
        private static final Typeface SERIF = Typeface.create("serif", Typeface.NORMAL);
        private static final String[] MONTHS = {"一月", "二月", "三月", "四月", "五月", "六月",
                "七月", "八月", "九月", "十月", "十一月", "十二月"};
        private static final String[] WEEKDAYS = {"星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六"};

        private MoonArt() { }

        private static void resetPaints(TileView t) {
            t.rnPaint.setAlpha(255);
            t.rnPaint.setShader(null);
            t.rnPaint.setStyle(Paint.Style.FILL);
            t.rnPaint.clearShadowLayer();
            t.rnStroke.setAlpha(255);
            t.rnStroke.setShader(null);
            t.rnStroke.setStyle(Paint.Style.STROKE);
            t.rnStroke.clearShadowLayer();
            t.rnText.setAlpha(255);
            t.rnText.setShader(null);
            t.rnText.setLetterSpacing(0f);
            t.rnText.setTextAlign(Paint.Align.LEFT);
            t.rnText.clearShadowLayer();
            t.rnText.setTypeface(Typeface.DEFAULT);
        }

        private static void text(Canvas c, TileView t, String s, float x, float y, float size, int color,
                                 Paint.Align align, boolean serif, float letterSpacing, int shadowColor) {
            if (s == null || s.isEmpty()) return;
            TextPaint tp = t.rnText;
            tp.setShader(null);
            tp.setTypeface(serif ? SERIF : Typeface.DEFAULT);
            tp.setTextSize(Math.max(6f, size));
            tp.setTextAlign(align);
            tp.setLetterSpacing(letterSpacing);
            tp.setColor(color);
            if (shadowColor != 0) tp.setShadowLayer(Math.max(1.5f, size * 0.12f), 0f, Math.max(1f, size * 0.04f), shadowColor);
            else tp.clearShadowLayer();
            c.drawText(s, x, y, tp);
            tp.setLetterSpacing(0f);
            tp.clearShadowLayer();
            tp.setTextAlign(Paint.Align.LEFT);
        }

        private static void textFit(Canvas c, TileView t, String s, float x, float y, float size, float maxW,
                                    int color, Paint.Align align, boolean serif, float letterSpacing, int shadowColor) {
            if (s == null || s.isEmpty()) return;
            TextPaint tp = t.rnText;
            tp.setShader(null);
            tp.setTypeface(serif ? SERIF : Typeface.DEFAULT);
            tp.setTextSize(Math.max(6f, size));
            tp.setTextAlign(align);
            tp.setLetterSpacing(letterSpacing);
            tp.setColor(color);
            if (shadowColor != 0) tp.setShadowLayer(Math.max(1.5f, size * 0.12f), 0f, Math.max(1f, size * 0.04f), shadowColor);
            else tp.clearShadowLayer();
            float w = tp.measureText(s);
            if (w > maxW && w > 0f) tp.setTextSize(Math.max(5f, tp.getTextSize() * maxW / w));
            c.drawText(s, x, y, tp);
            tp.setLetterSpacing(0f);
            tp.clearShadowLayer();
            tp.setTextAlign(Paint.Align.LEFT);
        }

        private static void sparkle(Canvas c, TileView t, float x, float y, float r, int color) {
            Paint p = t.rnPaint;
            p.setStyle(Paint.Style.FILL);
            p.setShader(null);
            p.setColor((color & 0x00FFFFFF) | 0x22000000);
            c.drawCircle(x, y, r * 1.45f, p);
            p.setColor(color);
            t.rnPath.reset();
            t.rnPath.moveTo(x, y - r);
            t.rnPath.quadTo(x + r * 0.14f, y - r * 0.14f, x + r, y);
            t.rnPath.quadTo(x + r * 0.14f, y + r * 0.14f, x, y + r);
            t.rnPath.quadTo(x - r * 0.14f, y + r * 0.14f, x - r, y);
            t.rnPath.quadTo(x - r * 0.14f, y - r * 0.14f, x, y - r);
            t.rnPath.close();
            c.drawPath(t.rnPath, p);
        }

        private static void drawCrescent(Canvas c, TileView t, float cx, float cy, float d, int color) {
            Path a = t.rnPath2;
            Path b = t.rnPath;
            a.reset();
            a.addCircle(cx, cy, d * 0.5f, Path.Direction.CW);
            b.reset();
            b.addCircle(cx + d * 0.19f, cy - d * 0.12f, d * 0.44f, Path.Direction.CW);
            try {
                a.op(b, Path.Op.DIFFERENCE);
            } catch (Throwable ignored) { Logs.once("TileView.java:7418", ignored); }
            t.rnPaint.setStyle(Paint.Style.FILL);
            t.rnPaint.setShader(null);
            t.rnPaint.setColor(color);
            c.drawPath(a, t.rnPaint);
        }

        /**
         * 月舷玻璃（2.0 改版）：夜海底色 + 月晕冷光 + 底部潮汐纹 + 右上月漩徽记 + 稀疏星点，
         * 描边改为左上亮、右下淡的银蓝渐变月缘。
         */
        static void drawGlass(Canvas c, TileView t) {
            float W = t.getWidth(), H = t.getHeight();
            if (W <= 0 || H <= 0) return;
            float rad = t.moonRadius(W, H);
            Paint p = t.rnPaint, s = t.rnStroke;
            p.setAlpha(255);
            p.setStyle(Paint.Style.FILL);
            p.clearShadowLayer();
            p.setShader(new LinearGradient(0, 0, W, H,
                    new int[]{0xF90E1B44, 0xF50A1738, 0xFB04091C},
                    new float[]{0f, 0.50f, 1f}, Shader.TileMode.CLAMP));
            c.drawRoundRect(0, 0, W, H, rad, rad, p);

            int save = c.save();
            t.rnPath.reset();
            t.rnPath.addRoundRect(0, 0, W, H, rad, rad, Path.Direction.CW);
            c.clipPath(t.rnPath);

            // 月晕冷光：左上冰蓝月光、右下靛蓝回光
            p.setShader(new RadialGradient(W * 0.12f, -H * 0.05f, Math.max(W, H) * 0.94f,
                    new int[]{0x405B92EC, 0x1C3D66C2, 0x00000000},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, p);
            p.setShader(new RadialGradient(W * 0.94f, H * 0.94f, Math.max(W, H) * 0.72f,
                    new int[]{0x26427AD0, 0x0F3560B0, 0x00000000},
                    new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, p);
            p.setShader(null);

            // 潮汐纹：底部三道缓缓起伏的月光水线（随 designPhase 轻漾）
            float ph = t.designPhase;
            s.setStyle(Paint.Style.STROKE);
            s.setShader(null);
            s.setStrokeCap(Paint.Cap.ROUND);
            int waves = t.sz == SZ_SMALL ? 1 : (t.sz == SZ_MEDIUM ? 2 : 3);
            for (int k = 0; k < waves; k++) {
                float y0 = H * (t.sz == SZ_SMALL ? 0.945f
                        : (t.sz == SZ_MEDIUM ? (k == 0 ? 0.905f : 0.952f)
                        : (k == 0 ? 0.845f : (k == 1 ? 0.900f : 0.952f))));
                float amp = H * (k == 0 ? 0.013f : 0.010f);
                float span = W * (k == 0 ? 0.52f : 0.42f);
                float twist = 2f * (float) Math.PI * (ph + k * 0.27f);
                t.rnPath.reset();
                int N = 22;
                for (int i = 0; i <= N; i++) {
                    float x = -W * 0.02f + (W * 1.04f) * i / N;
                    float y = y0 + (float) Math.sin((x / span) * Math.PI * 2f + twist) * amp
                            * (0.55f + 0.45f * (float) Math.sin(x / W * Math.PI));
                    if (i == 0) t.rnPath.moveTo(x, y); else t.rnPath.lineTo(x, y);
                }
                s.setColor(k == 0 ? 0x2B9FC8FF : (k == 1 ? 0x1F7FB8F0 : 0x167FB8F0));
                s.setStrokeWidth(Math.max(1f, t.dens * (k == 0 ? 1.0f : 0.8f)));
                c.drawPath(t.rnPath, s);
            }

            // 月漩徽记（右上）：两枚月牙旋臂环抱空月之核 —— 空月之歌的标志性「月漩」
            if (t.sz != SZ_SMALL) {
                float rr = Math.min(W, H) * (t.sz == SZ_WIDE ? 0.28f : 0.25f);
                float cx = W * 0.905f, cy = H * 0.135f;
                float rot0 = -38f;
                s.setStyle(Paint.Style.STROKE);
                s.setStrokeCap(Paint.Cap.ROUND);
                p.setStyle(Paint.Style.FILL);
                p.setShader(new RadialGradient(cx, cy, rr * 0.42f,
                        new int[]{0x668FC8FF, 0x1C7FB8F0, 0x00000000},
                        new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP));
                c.drawCircle(cx, cy, rr * 0.42f, p);
                p.setShader(null);
                float ra = rr * 0.92f;
                t.rnRect.set(cx - ra, cy - ra, cx + ra, cy + ra);
                s.setColor(0x3D9FC8FF);
                s.setStrokeWidth(Math.max(1f, rr * 0.075f));
                c.drawArc(t.rnRect, rot0, 205f, false, s);
                float rb = rr * 1.12f;
                t.rnRect.set(cx - rb, cy - rb, cx + rb, cy + rb);
                s.setColor(0x2A7FB8F0);
                s.setStrokeWidth(Math.max(1f, rr * 0.055f));
                c.drawArc(t.rnRect, rot0 + 172f, 165f, false, s);
                float rc = rr * 0.62f;
                t.rnRect.set(cx - rc, cy - rc, cx + rc, cy + rc);
                s.setColor(0x2E8FC6FF);
                s.setStrokeWidth(Math.max(1f, rr * 0.045f));
                c.drawArc(t.rnRect, rot0 + 95f, 120f, false, s);
            }

            // 稀疏星点（每块磁贴种子固定，不随动画跳动）
            int stars = t.sz == SZ_WIDE ? 30 : (t.sz == SZ_MEDIUM ? 13 : 4);
            java.util.Random rnd = new java.util.Random(0x4D4F4F4EL ^ (t.hashCode() * 2654435761L)
                    ^ ((long) W * 131L) ^ ((long) H * 17L));
            for (int i = 0; i < stars; i++) {
                float x = rnd.nextFloat() * W, y = rnd.nextFloat() * H;
                float rr = (0.50f + rnd.nextFloat() * 1.05f) * t.dens;
                int a = 0x22 + rnd.nextInt(0x48);
                p.setColor((a << 24) | ((i % 6 == 0) ? 0x9CC7FF : 0xDCEBFF));
                c.drawCircle(x, y, rr, p);
                if (t.sz != SZ_SMALL && i < 2) {
                    sparkle(c, t, x, y, rr * 3.2f, (Math.min(255, a + 54) << 24) | 0xEAF3FF);
                }
            }
            c.restoreToCount(save);

            // 月缘：左上亮、右下淡的银蓝渐变细描边
            s.setStyle(Paint.Style.STROKE);
            s.setShader(new LinearGradient(0, 0, W, H,
                    new int[]{0xA6DCEBFF, 0x4D8FC6FF, 0x267FB8F0},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            s.setStrokeWidth(Math.max(1f, t.dens * 0.95f));
            c.drawRoundRect(0.5f, 0.5f, W - 0.5f, H - 0.5f, Math.max(0f, rad - 0.5f), Math.max(0f, rad - 0.5f), s);
            s.setShader(null);
            // 顶部一段月光高光
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0, 0, W, 0,
                    new int[]{0x00EAF3FF, 0x66EAF3FF, 0x00EAF3FF},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(rad * 0.55f, Math.max(0.5f, t.dens * 0.45f), W - rad * 0.55f,
                    Math.max(1.6f, t.dens * 1.35f), p);
            p.setShader(null);
            resetPaints(t);
        }

/**
         * 空月环（3.0 改版）：银白「空月」环抱深空月心 —— 银白受光渐变 + 月海暗纹 + 银缘，
         * 外圈 28 枚朔望刻度星冕，一道月光沿月缘流转。r 为月环外径。
         */
        private static void moonDisc(Canvas c, TileView t, float cx, float cy, float r, float phase, boolean orbit) {
            Paint p = t.rnPaint, s = t.rnStroke;
            float hr = r * 0.735f;
            // 月晕
            p.setStyle(Paint.Style.FILL);
            p.setShader(new RadialGradient(cx, cy, r * 1.70f,
                    new int[]{0x4A9BC8FF, 0x1F578FDE, 0x00000000},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r * 1.70f, p);

            // 朔望刻度星冕（仅带轨环的磁贴）
            if (orbit) {
                float tr = r * 1.235f;
                s.setStyle(Paint.Style.STROKE);
                s.setShader(null);
                s.setStrokeCap(Paint.Cap.ROUND);
                s.setColor(0x247FB8F0);
                s.setStrokeWidth(Math.max(1f, r * 0.012f));
                c.drawCircle(cx, cy, tr - r * 0.028f, s);
                for (int i = 0; i < 28; i++) {
                    double a = Math.toRadians(i * (360.0 / 28.0) - 90.0);
                    boolean longT = (i % 7 == 0);
                    float r1 = tr - r * (longT ? 0.095f : 0.050f);
                    float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
                    s.setColor(longT ? 0xB3C4DEFF : 0x66A9C9F2);
                    s.setStrokeWidth(Math.max(1f, r * (longT ? 0.030f : 0.020f)));
                    c.drawLine(cx + ca * r1, cy + sa * r1, cx + ca * tr, cy + sa * tr, s);
                }
            }

            // 月环本体：上亮下冷的银白渐变 + 月海暗纹
            int save = c.save();
            t.rnPath.reset();
            t.rnPath.addCircle(cx, cy, r, Path.Direction.CW);
            c.clipPath(t.rnPath);
            p.setShader(new LinearGradient(cx, cy - r, cx, cy + r,
                    new int[]{0xFFFBFDFF, 0xFFE3EEFB, 0xFFA9C7EF},
                    new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r, p);
            float[][] maria = {
                    {-0.44f, -0.30f, 0.28f, 0x36}, {0.30f, -0.48f, 0.24f, 0x2E}, {0.54f, 0.12f, 0.22f, 0x2C},
                    {-0.12f, 0.44f, 0.26f, 0x30}, {-0.62f, 0.18f, 0.17f, 0x2A}, {0.12f, -0.06f, 0.14f, 0x1E}
            };
            for (float[] m : maria) {
                float mx = cx + m[0] * r, my = cy + m[1] * r, mr = m[2] * r;
                p.setShader(new RadialGradient(mx, my, mr,
                        new int[]{(((int) m[3]) << 24) | 0x5E80BC, 0x005E80BC},
                        new float[]{0f, 1f}, Shader.TileMode.CLAMP));
                c.drawCircle(mx, my, mr, p);
            }
            p.setShader(null);
            c.restoreToCount(save);

            // 深空月心（空月）
            p.setShader(new RadialGradient(cx, cy - hr * 0.30f, hr * 1.45f,
                    new int[]{0xFF10224C, 0xFF0A1636, 0xFF060C22},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, hr, p);
            p.setShader(null);
            // 月心内影（上缘被月环遮住的暗影）
            s.setStyle(Paint.Style.STROKE);
            s.setShader(null);
            s.setStrokeCap(Paint.Cap.ROUND);
            float ih = hr * 0.975f;
            t.rnRect.set(cx - ih, cy - ih, cx + ih, cy + ih);
            s.setColor(0x66000000);
            s.setStrokeWidth(Math.max(2f, r * 0.050f));
            c.drawArc(t.rnRect, 196f, 148f, false, s);
            // 月心缘
            s.setColor(0x73C4DEFF);
            s.setStrokeWidth(Math.max(1f, r * 0.018f));
            c.drawCircle(cx, cy, hr, s);
            // 月环外缘
            s.setColor(0xCCFFFFFF);
            s.setStrokeWidth(Math.max(1f, r * 0.020f));
            c.drawCircle(cx, cy, r, s);

            // 月光流转：一道柔光沿月缘慢扫
            float a0 = phase * 360f;
            t.rnRect.set(cx - r, cy - r, cx + r, cy + r);
            s.setColor(0x40EAF5FF);
            s.setStrokeWidth(Math.max(2f, r * 0.090f));
            c.drawArc(t.rnRect, a0, 54f, false, s);
            s.setColor(0xE6FFFFFF);
            s.setStrokeWidth(Math.max(1f, r * 0.024f));
            c.drawArc(t.rnRect, a0 + 8f, 38f, false, s);

            // 星芒
            sparkle(c, t, cx + r * 0.72f, cy - r * 0.82f, Math.max(2.4f, r * 0.085f), 0xE6F5FBFF);
            resetPaints(t);
        }

        /** 线稿功能磁贴的月曜圆盘：同为空月环。 */
        private static void lineHalo(Canvas c, TileView t, float cx, float cy, float r, float phase) {
            moonDisc(c, t, cx, cy, r, phase, true);
        }

        private static void sectionLabel(Canvas c, TileView t, float x, float y, String cn, String en, float size) {
            sparkle(c, t, x + size * 0.34f, y - size * 0.30f, size * 0.46f, 0xFFDCEBFF);
            TextPaint tp = t.rnText;
            tp.setShader(null);
            tp.setTypeface(SERIF);
            tp.setTextSize(Math.max(6.5f, size));
            tp.setTextAlign(Paint.Align.LEFT);
            tp.setLetterSpacing(0.12f);
            tp.setColor(ICE);
            tp.setShadowLayer(Math.max(1.5f, size * 0.14f), 0f, Math.max(1f, size * 0.04f), 0x99040A1C);
            float tx = x + size * 0.86f;
            c.drawText(cn, tx, y, tp);
            float w = tp.measureText(cn);
            if (en != null && !en.isEmpty()) {
                tp.setTextSize(Math.max(5f, size * 0.60f));
                tp.setLetterSpacing(0.28f);
                tp.setColor(DIM);
                tp.clearShadowLayer();
                c.drawText(en, tx + w + size * 0.46f, y, tp);
            }
            tp.setLetterSpacing(0f);
            tp.clearShadowLayer();
            tp.setTextAlign(Paint.Align.LEFT);
        }

        private static void tempText(Canvas c, TileView t, String num, float x, float baseY, float size,
                                     float maxW, int shadowColor) {
            TextPaint tp = t.rnText;
            tp.setShader(null);
            tp.setTypeface(SERIF);
            tp.setTextSize(Math.max(8f, size));
            tp.setTextAlign(Paint.Align.LEFT);
            tp.setLetterSpacing(0.01f);
            tp.setColor(ICE);
            if (shadowColor != 0) tp.setShadowLayer(Math.max(2f, size * 0.10f), 0f, Math.max(1f, size * 0.04f), shadowColor);
            else tp.clearShadowLayer();
            float w = tp.measureText(num);
            if (w > maxW && w > 0f) {
                tp.setTextSize(tp.getTextSize() * maxW / w);
                w = tp.measureText(num);
            }
            c.drawText(num, x, baseY, tp);
            float ts = tp.getTextSize();
            tp.setTextSize(ts * 0.36f);
            tp.setColor(0xFFDCEBFF);
            tp.clearShadowLayer();
            c.drawText("°", x + w + ts * 0.015f, baseY - ts * 0.46f, tp);
            resetPaints(t);
        }

        private static void drawIconAt(Canvas c, TileView t, float cx, float cy, float size, int fallbackGlyph, float glyphSize) {
            if (t.icon != null && !t.icon.isRecycled()) {
                float is = size;
                t.rnRect.set(cx - is / 2f, cy - is / 2f, cx + is / 2f, cy + is / 2f);
                t.iconPaint.setAlpha(255);
                c.drawBitmap(t.icon, null, t.rnRect, t.iconPaint);
            } else {
                t.drawRnGlyph(c, fallbackGlyph, cx, cy, glyphSize, ICE, Math.max(1.3f, glyphSize * 0.055f));
            }
        }

        // ---------- 应用磁贴 ----------
        private static void drawApp(Canvas c, TileView t) {
            float W = t.getWidth(), H = t.getHeight();
            String nm = t.label == null ? "" : t.label.trim();
            if (t.sz == SZ_SMALL) {
                float side = Math.min(W, H) * 0.63f;
                float gap = W * 0.03f;
                float labelSize = Math.max(8.5f, Math.min(W * 0.093f, H * 0.095f));
                float total = side + gap + labelSize * 1.15f;
                float top = (H - total) / 2f;
                float cx = W / 2f, cy = top + side / 2f, r = side * 0.5f;
                moonDisc(c, t, cx, cy, r, t.designPhase, true);
                drawIconAt(c, t, cx, cy, side * 0.56f, 8, side * 0.27f);
                if (!nm.isEmpty()) textFit(c, t, nm, cx, top + side + gap + labelSize * 0.85f, labelSize,
                        W * 0.92f, ICE, Paint.Align.CENTER, true, 0.02f, 0xCC040A1C);
            } else if (t.sz == SZ_MEDIUM) {
                float side = Math.min(W, H) * 0.58f;
                float gap = W * 0.040f;
                float labelSize = W * 0.078f;
                float total = side + gap + labelSize * 1.15f;
                float top = (H - total) / 2f;
                float cx = W / 2f, cy = top + side / 2f, r = side * 0.5f;
                moonDisc(c, t, cx, cy, r, t.designPhase, true);
                drawIconAt(c, t, cx, cy, side * 0.56f, 8, side * 0.27f);
                if (!nm.isEmpty()) textFit(c, t, nm, cx, top + side + gap + labelSize * 0.85f, labelSize,
                        W * 0.88f, ICE, Paint.Align.CENTER, true, 0.04f, 0xCC040A1C);
            } else {
                float r = Math.min(H * 0.30f, W * 0.14f);
                float cx = W * 0.225f, cy = H * 0.50f;
                moonDisc(c, t, cx, cy, r, t.designPhase, true);
                drawIconAt(c, t, cx, cy, r * 1.14f, 8, r * 0.64f);
                if (nm.isEmpty()) nm = "应用";
                float size = Math.min(H * 0.27f, W * 0.095f);
                textFit(c, t, nm, W * 0.43f, H * 0.53f, size, W * 0.50f, ICE, Paint.Align.LEFT, true, 0.06f, 0xCC040A1C);
                t.rnPaint.setStyle(Paint.Style.FILL);
                t.rnPaint.setShader(new LinearGradient(W * 0.43f, 0, W * 0.92f, 0,
                        new int[]{0x997FB8F0, 0x227FB8F0, 0x007FB8F0},
                        new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP));
                c.drawRect(W * 0.43f, H * 0.62f, W * 0.92f, H * 0.62f + Math.max(1f, t.dens * 0.75f), t.rnPaint);
                t.rnPaint.setShader(null);
                text(c, t, "SONG OF THE WELKIN MOON", W * 0.43f, H * 0.74f,
                        Math.max(7f, Math.min(H * 0.062f, W * 0.025f)), DIM, Paint.Align.LEFT, false, 0.24f, 0);
                sparkle(c, t, W * 0.43f + Math.max(6f, H * 0.03f), H * 0.87f, Math.max(3f, H * 0.036f), 0xBFDCEBFF);
            }
            resetPaints(t);
        }

        private static void drawMore(Canvas c, TileView t) {
            float W = t.getWidth(), H = t.getHeight();
            if (t.sz == SZ_WIDE) {
                float r = Math.min(H * 0.32f, W * 0.14f);
                float cx = W * 0.235f, cy = H * 0.50f;
                lineHalo(c, t, cx, cy, r, t.designPhase);
                plusGlyph(c, t, cx, cy, r * 0.42f);
                wideName(c, t, "全部应用", "ALL APPS");
            } else if (t.sz == SZ_MEDIUM) {
                float r = Math.min(W, H) * 0.26f;
                float cx = W / 2f, cy = H * 0.42f;
                lineHalo(c, t, cx, cy, r, t.designPhase);
                plusGlyph(c, t, cx, cy, r * 0.44f);
                textFit(c, t, "全部应用", cx, H * 0.868f, W * 0.076f, W * 0.86f, ICE,
                        Paint.Align.CENTER, true, 0.06f, 0xCC040A1C);
            } else {
                float r = Math.min(W, H) * 0.275f;
                float cx = W / 2f, cy = H * 0.42f;
                lineHalo(c, t, cx, cy, r, t.designPhase);
                plusGlyph(c, t, cx, cy, r * 0.44f);
                textFit(c, t, "全部应用", cx, H * 0.868f, Math.max(8f, W * 0.082f), W * 0.9f, ICE,
                        Paint.Align.CENTER, true, 0.04f, 0xCC040A1C);
            }
            resetPaints(t);
        }

        private static void plusGlyph(Canvas c, TileView t, float cx, float cy, float half) {
            Paint s = t.rnStroke;
            s.setStyle(Paint.Style.STROKE);
            s.setShader(null);
            s.setStrokeCap(Paint.Cap.ROUND);
            s.setColor(ICE);
            s.setStrokeWidth(Math.max(1.8f, half * 0.24f));
            c.drawLine(cx - half, cy, cx + half, cy, s);
            c.drawLine(cx, cy - half, cx, cy + half, s);
            s.setStrokeWidth(Math.max(1f, half * 0.13f));
            s.setColor(0x667FB8F0);
            t.rnRect.set(cx - half * 1.55f, cy - half * 1.55f, cx + half * 1.55f, cy + half * 1.55f);
            c.drawCircle(cx, cy, half * 1.55f, s);
        }

        private static void wideName(Canvas c, TileView t, String name, String en) {
            float W = t.getWidth(), H = t.getHeight();
            textFit(c, t, name, W * 0.43f, H * 0.53f, Math.min(H * 0.25f, W * 0.09f), W * 0.50f,
                    ICE, Paint.Align.LEFT, true, 0.06f, 0xCC040A1C);
            t.rnPaint.setStyle(Paint.Style.FILL);
            t.rnPaint.setShader(new LinearGradient(W * 0.43f, 0, W * 0.92f, 0,
                    new int[]{0x997FB8F0, 0x227FB8F0, 0x007FB8F0},
                    new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(W * 0.43f, H * 0.62f, W * 0.92f, H * 0.62f + Math.max(1f, t.dens * 0.75f), t.rnPaint);
            t.rnPaint.setShader(null);
            if (en != null && !en.isEmpty()) {
                text(c, t, en, W * 0.43f, H * 0.74f, Math.max(7f, Math.min(H * 0.062f, W * 0.025f)),
                        DIM, Paint.Align.LEFT, false, 0.24f, 0);
            }
            sparkle(c, t, W * 0.43f + Math.max(6f, H * 0.03f), H * 0.87f, Math.max(3f, H * 0.036f), 0xBFDCEBFF);
        }

        // ---------- 设计磁贴 ----------
        static void drawDesign(Canvas c, TileView t) {
            switch (t.design) {
                case DESIGN_CLOCK:
                    drawClock(c, t, java.util.Calendar.getInstance(),
                            java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY),
                            java.util.Calendar.getInstance().get(java.util.Calendar.MINUTE));
                    break;
                case DESIGN_WEATHER: drawWeather(c, t); break;
                case DESIGN_CALENDAR: drawCalendar(c, t); break;
                case DESIGN_CONTACTS: drawContacts(c, t); break;
                case DESIGN_GALLERY: drawGallery(c, t); break;
                case DESIGN_SETTINGS: drawGlyphTile(c, t, "设置", "SETTINGS", 1); break;
                case DESIGN_FILES: drawGlyphTile(c, t, "文件", "FILES", 2); break;
                case DESIGN_SMS: drawGlyphTile(c, t, "短信", "MESSAGES", 3); break;
                case DESIGN_CAMERA: drawGlyphTile(c, t, "相机", "CAMERA", 4); break;
                case DESIGN_NOTES: drawGlyphTile(c, t, "笔记", "NOTES", 5); break;
                case DESIGN_CALC: drawGlyphTile(c, t, "计算器", "CALCULATOR", 6); break;
                case DESIGN_RECORDER: drawGlyphTile(c, t, "录音机", "RECORDER", 7); break;
                case DESIGN_MORE: drawMore(c, t); break;
                default: drawApp(c, t); break;
            }
        }

        private static void drawGlyphTile(Canvas c, TileView t, String name, String en, int type) {
            float W = t.getWidth(), H = t.getHeight();
            if (t.sz == SZ_WIDE) {
                float r = Math.min(H * 0.32f, W * 0.14f);
                float cx = W * 0.235f, cy = H * 0.50f;
                lineHalo(c, t, cx, cy, r, t.designPhase);
                t.drawRnGlyph(c, type, cx, cy, r * 0.88f, ICE, Math.max(1.6f, r * 0.055f));
                wideName(c, t, name, en);
            } else {
                float min = Math.min(W, H);
                float r = min * (t.sz == SZ_SMALL ? 0.275f : 0.26f);
                float cx = W / 2f, cy = H * (t.sz == SZ_SMALL ? 0.42f : 0.42f);
                lineHalo(c, t, cx, cy, r, t.designPhase);
                t.drawRnGlyph(c, type, cx, cy, r * 0.88f, ICE, Math.max(1.5f, r * 0.055f));
                float labelSize = t.sz == SZ_SMALL ? Math.max(8.5f, Math.min(W * 0.085f, H * 0.09f)) : W * 0.076f;
                textFit(c, t, name, cx, H * 0.868f, labelSize, W * 0.90f,
                        ICE, Paint.Align.CENTER, true, 0.05f, 0xCC040A1C);
            }
            resetPaints(t);
        }

        private static void drawClockHand(Canvas c, TileView t, float cx, float cy, float len, float deg, float width, int color) {
            Paint p = t.rnPaint;
            p.setStyle(Paint.Style.FILL);
            p.setShader(null);
            p.clearShadowLayer();
            p.setColor(color);
            c.save();
            c.rotate(deg, cx, cy);
            t.rnRect.set(cx - width / 2f, cy - len, cx + width / 2f, cy + width * 0.55f);
            c.drawRoundRect(t.rnRect, width / 2f, width / 2f, p);
            c.restore();
        }

        /** 时钟：小尺寸月面指针，中/宽尺寸衬线大字 + 月相日期。 */
        static void drawClock(Canvas c, TileView t, java.util.Calendar cal, int hh, int mm) {
            float W = t.getWidth(), H = t.getHeight();
            float phase = t.designPhase;
            if (t.sz == SZ_SMALL) {
                float r = Math.min(W, H) * 0.32f;
                float cx = W / 2f, cy = H * 0.465f;
                moonDisc(c, t, cx, cy, r, phase, true);
                Paint s = t.rnStroke;
                s.setStyle(Paint.Style.STROKE);
                s.setShader(null);
                s.setStrokeCap(Paint.Cap.ROUND);
                s.setColor(0x8CDCEBFF);
                s.setStrokeWidth(Math.max(1f, r * 0.045f));
                for (int i = 0; i < 12; i++) {
                    double a = i * Math.PI / 6.0;
                    float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
                    float r1 = r * (i % 3 == 0 ? 0.54f : 0.60f), r2 = r * 0.685f;
                    c.drawLine(cx + ca * r1, cy + sa * r1, cx + ca * r2, cy + sa * r2, s);
                }
                float hAng = (hh % 12 + mm / 60f) * 30f - 90f;
                float mAng = mm * 6f - 90f;
                drawClockHand(c, t, cx, cy, r * 0.38f, hAng, Math.max(2.2f, r * 0.075f), ICE);
                drawClockHand(c, t, cx, cy, r * 0.56f, mAng, Math.max(1.6f, r * 0.050f), 0xFFDCEBFF);
                t.rnPaint.setStyle(Paint.Style.FILL);
                t.rnPaint.setShader(null);
                t.rnPaint.setColor(ICE);
                c.drawCircle(cx, cy, r * 0.062f, t.rnPaint);
                t.rnPaint.setColor(DEEP);
                c.drawCircle(cx, cy, r * 0.026f, t.rnPaint);
                resetPaints(t);
                return;
            }
            int month = cal.get(java.util.Calendar.MONTH);
            int day = cal.get(java.util.Calendar.DAY_OF_MONTH);
            int year = cal.get(java.util.Calendar.YEAR);
            int dow = cal.get(java.util.Calendar.DAY_OF_WEEK) - 1;
            if (dow < 0 || dow > 6) dow = 0;
            String ts = String.format(java.util.Locale.US, "%02d:%02d", hh, mm);
            if (t.sz == SZ_WIDE) {
                float pad = W * 0.055f;
                sectionLabel(c, t, pad, H * 0.16f, "时刻", "HOROLOGIUM", Math.max(8f, Math.min(H * 0.072f, W * 0.03f)));
                float size = Math.min(W * 0.16f, H * 0.50f);
                textFit(c, t, ts, pad, H * 0.60f, size, W * 0.52f, ICE, Paint.Align.LEFT, true, 0.02f, 0xCC040A1C);
                text(c, t, (month + 1) + "月" + day + "日 · " + WEEKDAYS[dow], pad, H * 0.79f,
                        Math.max(9f, Math.min(H * 0.078f, W * 0.035f)), MIST, Paint.Align.LEFT, true, 0.06f, 0);
                float r = Math.min(H * 0.245f, W * 0.115f);
                float cx = W * 0.81f, cy = H * 0.43f;
                moonDisc(c, t, cx, cy, r, phase, true);
                textFit(c, t, String.valueOf(day), cx, cy + r * 0.28f, r * 0.86f, r * 1.14f,
                        ICE, Paint.Align.CENTER, true, 0f, 0xCC040A1C);
                text(c, t, String.valueOf(year), cx, H * 0.80f, Math.max(8f, Math.min(H * 0.068f, W * 0.030f)),
                        DIM, Paint.Align.CENTER, false, 0.22f, 0);
            } else {
                float pad = W * 0.08f;
                sectionLabel(c, t, pad, H * 0.13f, "时刻", "HOROLOGIUM", Math.max(8f, Math.min(W * 0.040f, H * 0.045f)));
                drawCrescent(c, t, W * 0.845f, H * 0.18f, H * 0.15f, 0xAAEAF3FF);
                sparkle(c, t, W * 0.925f, H * 0.115f, W * 0.020f, 0xCCEAF3FF);
                textFit(c, t, ts, W / 2f, H * 0.555f, W * 0.30f, W * 0.82f, ICE, Paint.Align.CENTER, true, 0.02f, 0xCC040A1C);
                t.rnPaint.setStyle(Paint.Style.FILL);
                t.rnPaint.setShader(new LinearGradient(W * 0.27f, 0, W * 0.73f, 0,
                        new int[]{0x007FB8F0, 0xAA9DC6F5, 0x007FB8F0},
                        new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                c.drawRect(W * 0.27f, H * 0.645f, W * 0.73f, H * 0.645f + Math.max(1f, t.dens * 0.7f), t.rnPaint);
                t.rnPaint.setShader(null);
                textFit(c, t, (month + 1) + "月" + day + "日 · " + WEEKDAYS[dow], W / 2f, H * 0.77f,
                        W * 0.058f, W * 0.84f, MIST, Paint.Align.CENTER, true, 0.06f, 0);
            }
            resetPaints(t);
        }

        private static void cloud(Canvas c, TileView t, float cx, float cy, float w, int color) {
            float r = w * 0.5f;
            Paint p = t.rnPaint;
            p.setStyle(Paint.Style.FILL);
            p.setShader(null);
            p.setColor(color);
            c.drawCircle(cx - r * 0.42f, cy + r * 0.12f, r * 0.36f, p);
            c.drawCircle(cx - r * 0.02f, cy - r * 0.18f, r * 0.46f, p);
            c.drawCircle(cx + r * 0.44f, cy + r * 0.04f, r * 0.34f, p);
            t.rnRect.set(cx - r * 0.74f, cy + r * 0.06f, cx + r * 0.78f, cy + r * 0.46f);
            c.drawRoundRect(t.rnRect, r * 0.20f, r * 0.20f, p);
            p.setColor(0x266285C4);
            c.drawCircle(cx - r * 0.06f, cy + r * 0.24f, r * 0.30f, p);
        }

        private static void drawWeatherIcon(Canvas c, TileView t, float cx, float cy, float r, int type, float phase) {
            Paint p = t.rnPaint, s = t.rnStroke;
            p.setStyle(Paint.Style.FILL);
            p.setShader(null);
            boolean showMoon = type != Weather.WX_OVERCAST && type != Weather.WX_FOG;
            if (showMoon) {
                float mx = cx - r * 0.10f, my = cy - r * 0.16f, mr = r * 0.56f;
                p.setShader(new RadialGradient(mx, my, mr * 1.85f,
                        new int[]{0x5A9BC8FF, 0x00000000}, new float[]{0f, 1f}, Shader.TileMode.CLAMP));
                c.drawCircle(mx, my, mr * 1.85f, p);
                p.setShader(null);
                if (type == Weather.WX_SUN) {
                    // 晴：一轮空月环 + 八芒
                    moonDisc(c, t, mx, my, mr, phase, false);
                    for (int i = 0; i < 8; i++) {
                        double a = phase * Math.PI * 2.0 + i * Math.PI / 4.0;
                        float sx = mx + (float) Math.cos(a) * mr * 1.74f;
                        float sy = my + (float) Math.sin(a) * mr * 1.74f;
                        sparkle(c, t, sx, sy, mr * 0.15f, 0xBFEAF3FF);
                    }
                } else {
                    // 云 / 雨 / 雪 / 雷：一弯空月（月牙开口朝右上）
                    drawCrescent(c, t, mx, my, mr * 2.0f, 0xF4F2F8FF);
                    sparkle(c, t, mx + mr * 1.46f, my - mr * 1.24f, mr * 0.18f, 0xCCEAF3FF);
                }
            }
            if (type != Weather.WX_SUN) cloud(c, t, cx + r * 0.12f, cy + r * 0.14f, r * 1.32f, 0xEDE8F2FF);
            s.setStyle(Paint.Style.STROKE);
            s.setShader(null);
            s.setStrokeCap(Paint.Cap.ROUND);
            s.setColor(0xCCBFE0FF);
            s.setStrokeWidth(Math.max(1.4f, r * 0.075f));
            if (type == Weather.WX_RAIN) {
                for (int i = -1; i <= 1; i++) {
                    float x = cx + r * 0.12f + i * r * 0.30f, y = cy + r * 0.48f;
                    c.drawLine(x, y, x - r * 0.10f, y + r * 0.32f, s);
                }
            } else if (type == Weather.WX_SNOW) {
                p.setColor(0xE6EAF3FF);
                for (int i = -1; i <= 1; i++) c.drawCircle(cx + r * 0.12f + i * r * 0.30f, cy + r * 0.62f, r * 0.065f, p);
            } else if (type == Weather.WX_FOG) {
                s.setColor(0x99BFE0FF);
                for (int i = 0; i < 3; i++) {
                    float y = cy - r * 0.10f + i * r * 0.26f;
                    float w = r * (i == 1 ? 0.84f : 0.64f);
                    c.drawLine(cx - w, y, cx + w, y, s);
                }
            } else if (type == Weather.WX_THUNDER) {
                t.rnPath.reset();
                float bx = cx + r * 0.12f, by = cy + r * 0.42f;
                t.rnPath.moveTo(bx + r * 0.08f, by);
                t.rnPath.lineTo(bx - r * 0.16f, by + r * 0.30f);
                t.rnPath.lineTo(bx + r * 0.02f, by + r * 0.30f);
                t.rnPath.lineTo(bx - r * 0.08f, by + r * 0.56f);
                t.rnPath.lineTo(bx + r * 0.20f, by + r * 0.24f);
                t.rnPath.lineTo(bx + r * 0.02f, by + r * 0.24f);
                t.rnPath.close();
                p.setColor(ICE);
                c.drawPath(t.rnPath, p);
            }
            resetPaints(t);
        }

        private static void drawWeather(Canvas c, TileView t) {
            float W = t.getWidth(), H = t.getHeight();
            String num = t.weatherTemp == null ? "" : t.weatherTemp.trim();
            num = num.replace("°", "").replace("℃", "").replace("C", "").trim();
            if (num.isEmpty()) num = "--";
            String cond = t.weatherCond == null ? "" : t.weatherCond;
            String air = t.weatherAir == null ? "" : t.weatherAir;
            String condLine = air.isEmpty() ? cond : (cond.isEmpty() ? "空气" + air : cond + " · 空气" + air);
            int icon = t.weatherIcon;
            float phase = t.designPhase;
            if (t.sz == SZ_SMALL) {
                sectionLabel(c, t, W * 0.11f, H * 0.19f, "天气", null, Math.max(7f, W * 0.076f));
                drawWeatherIcon(c, t, W * 0.73f, H * 0.25f, W * 0.16f, icon, phase);
                tempText(c, t, num, W * 0.11f, H * 0.62f, W * 0.31f, W * 0.46f, 0xCC040A1C);
                textFit(c, t, condLine, W * 0.11f, H * 0.87f, Math.max(6.5f, W * 0.060f), W * 0.80f,
                        MIST, Paint.Align.LEFT, false, 0.04f, 0);
                resetPaints(t);
                return;
            }
            if (t.sz == SZ_WIDE) {
                float pad = W * 0.052f;
                sectionLabel(c, t, pad, H * 0.15f, "天气", "WEATHER", Math.max(8f, Math.min(W * 0.02f, H * 0.062f)));
                if (!t.wbCity.isEmpty()) {
                    text(c, t, t.wbCity, pad, H * 0.275f, Math.max(8f, Math.min(W * 0.028f, H * 0.066f)),
                            MIST, Paint.Align.LEFT, false, 0.14f, 0);
                }
                drawWeatherIcon(c, t, W * 0.77f, H * 0.40f, Math.min(H * 0.25f, W * 0.11f), icon, phase);
                tempText(c, t, num, pad, H * 0.64f, Math.min(W * 0.17f, H * 0.46f), W * 0.34f, 0xCC040A1C);
                textFit(c, t, condLine, pad, H * 0.90f, Math.max(8f, Math.min(W * 0.036f, H * 0.072f)),
                        W * 0.48f, ICE, Paint.Align.LEFT, false, 0.06f, 0);
                String hi = t.wbHigh.isEmpty() ? "—" : t.wbHigh;
                String lo = t.wbLow.isEmpty() ? "—" : t.wbLow;
                text(c, t, "最高 " + hi, W - pad, H * 0.82f, Math.max(7.5f, Math.min(W * 0.028f, H * 0.058f)),
                        MIST, Paint.Align.RIGHT, true, 0.06f, 0);
                text(c, t, "最低 " + lo, W - pad, H * 0.93f, Math.max(7.5f, Math.min(W * 0.028f, H * 0.058f)),
                        DIM, Paint.Align.RIGHT, true, 0.06f, 0);
            } else {
                float pad = W * 0.07f;
                sectionLabel(c, t, pad, H * 0.13f, "天气", "WEATHER", Math.max(7.5f, W * 0.038f));
                if (!t.wbCity.isEmpty()) {
                    text(c, t, t.wbCity, W - pad, H * 0.13f, Math.max(7.5f, W * 0.040f),
                            MIST, Paint.Align.RIGHT, false, 0.12f, 0);
                }
                drawWeatherIcon(c, t, W * 0.755f, H * 0.39f, H * 0.20f, icon, phase);
                tempText(c, t, num, pad, H * 0.585f, W * 0.31f, W * 0.50f, 0xCC040A1C);
                t.rnPaint.setStyle(Paint.Style.FILL);
                t.rnPaint.setShader(new LinearGradient(pad, 0, W - pad, 0,
                        new int[]{0x887FB8F0, 0x227FB8F0, 0x007FB8F0},
                        new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                c.drawRect(pad, H * 0.715f, W - pad, H * 0.715f + Math.max(1f, t.dens * 0.7f), t.rnPaint);
                t.rnPaint.setShader(null);
                textFit(c, t, condLine, pad, H * 0.83f, W * 0.052f, W * 0.56f,
                        ICE, Paint.Align.LEFT, false, 0.06f, 0);
                String hi = t.wbHigh.isEmpty() ? "—" : t.wbHigh;
                String lo = t.wbLow.isEmpty() ? "—" : t.wbLow;
                text(c, t, "最高 " + hi, W - pad, H * 0.82f, W * 0.042f, MIST, Paint.Align.RIGHT, true, 0.04f, 0);
                text(c, t, "最低 " + lo, W - pad, H * 0.915f, W * 0.042f, DIM, Paint.Align.RIGHT, true, 0.04f, 0);
            }
            resetPaints(t);
        }

        private static void drawCalendar(Canvas c, TileView t) {
            float W = t.getWidth(), H = t.getHeight();
            java.util.Calendar now = java.util.Calendar.getInstance();
            int month = now.get(java.util.Calendar.MONTH);
            int year = now.get(java.util.Calendar.YEAR);
            int today = now.get(java.util.Calendar.DAY_OF_MONTH);
            if (t.sz == SZ_SMALL) {
                float cx = W / 2f, cy = H * 0.43f, r = Math.min(W, H) * 0.30f;
                lineHalo(c, t, cx, cy, r, t.designPhase);
                textFit(c, t, MONTHS[month], cx, cy - r * 0.33f, r * 0.27f, r * 1.10f,
                        MIST, Paint.Align.CENTER, true, 0.08f, 0);
                textFit(c, t, String.valueOf(today), cx, cy + r * 0.22f, r * 0.80f, r * 1.10f,
                        ICE, Paint.Align.CENTER, true, 0f, 0x99040A1C);
                textFit(c, t, "日历", cx, H * 0.86f, Math.max(8.5f, Math.min(W * 0.085f, H * 0.09f)),
                        W * 0.88f, ICE, Paint.Align.CENTER, true, 0.06f, 0xCC040A1C);
                resetPaints(t);
                return;
            }
            float padX = W * 0.075f;
            float gLeft, gRight, gTop, weekY, weekSize;
            if (t.sz == SZ_WIDE) {
                float lx = W * 0.052f;
                sectionLabel(c, t, lx, H * 0.15f, "日历", "CALENDAR", Math.max(8f, Math.min(W * 0.028f, H * 0.062f)));
                textFit(c, t, MONTHS[month], lx, H * 0.40f, Math.min(W * 0.062f, H * 0.20f), W * 0.24f,
                        ICE, Paint.Align.LEFT, true, 0.04f, 0xAA040A1C);
                text(c, t, String.valueOf(year), lx, H * 0.53f, Math.max(8f, Math.min(W * 0.036f, H * 0.082f)),
                        MIST, Paint.Align.LEFT, false, 0.16f, 0);
                drawCrescent(c, t, W * 0.20f, H * 0.75f, H * 0.20f, 0x779CC8FF);
                sparkle(c, t, W * 0.255f, H * 0.68f, H * 0.035f, 0xBFDCEBFF);
                t.rnPaint.setStyle(Paint.Style.FILL);
                t.rnPaint.setColor(0x2E7FB8F0);
                c.drawRect(W * 0.305f, H * 0.13f, W * 0.305f + Math.max(1f, t.dens * 0.7f), H * 0.87f, t.rnPaint);
                gLeft = W * 0.35f;
                gRight = W - lx;
                weekY = H * 0.18f;
                gTop = H * 0.26f;
                weekSize = Math.max(7f, Math.min(W * 0.025f, H * 0.055f));
            } else {
                textFit(c, t, MONTHS[month], padX, H * 0.155f, W * 0.095f, W * 0.46f,
                        ICE, Paint.Align.LEFT, true, 0.06f, 0xAA040A1C);
                text(c, t, String.valueOf(year), W - padX, H * 0.155f, W * 0.050f, DIM,
                        Paint.Align.RIGHT, false, 0.12f, 0);
                gLeft = padX;
                gRight = W - padX;
                weekY = H * 0.24f;
                gTop = H * 0.295f;
                weekSize = Math.max(7f, W * 0.038f);
            }
            String[] wd = {"一", "二", "三", "四", "五", "六", "日"};
            float cellW = (gRight - gLeft) / 7f;
            for (int i = 0; i < 7; i++) {
                text(c, t, wd[i], gLeft + cellW * (i + 0.5f), weekY, weekSize,
                        i >= 5 ? MIST : DIM, Paint.Align.CENTER, false, 0f, 0);
            }
            java.util.Calendar first = (java.util.Calendar) now.clone();
            first.set(java.util.Calendar.DAY_OF_MONTH, 1);
            int offset = (first.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7;
            int days = now.getActualMaximum(java.util.Calendar.DAY_OF_MONTH);
            int weeks = Math.max(5, (offset + days + 6) / 7);
            float gridH = H * 0.87f - gTop;
            float rowH = gridH / weeks;
            float todayR = Math.min(cellW, rowH) * 0.42f;
            for (int d = 1; d <= days; d++) {
                int idx = offset + d - 1;
                int rr = idx / 7, col = idx % 7;
                float cx = gLeft + cellW * (col + 0.5f);
                float cy = gTop + rowH * (rr + 0.5f);
                float tsz = Math.min(cellW, rowH) * 0.48f;
                if (d == today) {
                    // 今日：一轮小满月（上左亮、下右暗的月面渐变 + 月晕）
                    Paint p = t.rnPaint;
                    p.setStyle(Paint.Style.FILL);
                    p.setShader(new RadialGradient(cx - todayR * 0.30f, cy - todayR * 0.34f, todayR * 1.45f,
                            new int[]{0xFFF7FBFF, 0xFFD3E5FF, 0xFF93B4E8},
                            new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                    p.setShadowLayer(Math.max(2f, todayR * 0.70f), 0f, 0f, 0x889BC8FF);
                    c.drawCircle(cx, cy, todayR, p);
                    p.clearShadowLayer();
                    p.setShader(null);
                }
                text(c, t, String.valueOf(d), cx, cy + tsz * 0.36f, tsz,
                        d == today ? DEEP : (col >= 5 ? MIST : ICE), Paint.Align.CENTER, false, 0f, 0);
            }
            resetPaints(t);
        }

        private static String contactInitial(String raw) {
            if (raw == null) return "联";
            String name = raw;
            int bar = raw.indexOf('|');
            if (bar >= 0) name = raw.substring(0, bar);
            name = name.trim();
            return name.isEmpty() ? "联" : name.substring(0, 1);
        }

        private static void drawContacts(Canvas c, TileView t) {
            float W = t.getWidth(), H = t.getHeight();
            boolean has = t.contactRows != null && t.contactRows.length > 0;
            if (t.sz == SZ_SMALL) {
                float cx = W / 2f, cy = H * 0.42f, r = Math.min(W, H) * 0.275f;
                lineHalo(c, t, cx, cy, r, t.designPhase);
                if (has) {
                    textFit(c, t, contactInitial(t.contactRows[0]), cx, cy + r * 0.30f, r * 0.86f, r * 1.1f,
                            ICE, Paint.Align.CENTER, true, 0f, 0);
                } else {
                    t.drawRnGlyph(c, 10, cx, cy, r * 0.90f, ICE, Math.max(1.5f, r * 0.055f));
                }
                textFit(c, t, "联系人", cx, H * 0.868f, Math.max(8.5f, Math.min(W * 0.085f, H * 0.09f)),
                        W * 0.88f, ICE, Paint.Align.CENTER, true, 0.05f, 0xCC040A1C);
                resetPaints(t);
                return;
            }
            if (t.sz == SZ_MEDIUM) {
                float cx = W / 2f, cy = H * 0.40f, r = Math.min(W, H) * 0.255f;
                lineHalo(c, t, cx, cy, r, t.designPhase);
                if (has) {
                    textFit(c, t, contactInitial(t.contactRows[0]), cx, cy + r * 0.30f, r * 0.86f, r * 1.1f,
                            ICE, Paint.Align.CENTER, true, 0f, 0);
                    textFit(c, t, t.formatContact(t.contactRows[0], true), cx, H * 0.80f, W * 0.064f, W * 0.86f,
                            ICE, Paint.Align.CENTER, true, 0.03f, 0xCC040A1C);
                } else {
                    t.drawRnGlyph(c, 10, cx, cy, r * 0.90f, ICE, Math.max(1.5f, r * 0.055f));
                    textFit(c, t, "暂无联系人", cx, H * 0.78f, W * 0.064f, W * 0.84f,
                            ICE, Paint.Align.CENTER, true, 0.05f, 0);
                    if (!t.contactsGranted) {
                        text(c, t, "去授权通讯录", cx, H * 0.88f, W * 0.044f, DIM, Paint.Align.CENTER, false, 0.06f, 0);
                    }
                }
                resetPaints(t);
                return;
            }
            float pad = W * 0.052f;
            sectionLabel(c, t, pad, H * 0.15f, "联系人", "CONTACTS", Math.max(8f, Math.min(W * 0.028f, H * 0.062f)));
            float cx = W * 0.23f, cy = H * 0.54f, r = Math.min(H * 0.28f, W * 0.13f);
            lineHalo(c, t, cx, cy, r, t.designPhase);
            if (has) {
                textFit(c, t, contactInitial(t.contactRows[0]), cx, cy + r * 0.30f, r * 0.86f, r * 1.1f,
                        ICE, Paint.Align.CENTER, true, 0f, 0);
            } else {
                t.drawRnGlyph(c, 10, cx, cy, r * 0.90f, ICE, Math.max(1.5f, r * 0.055f));
            }
            float tx = W * 0.43f;
            if (!has) {
                textFit(c, t, "暂无联系人", tx, H * 0.52f, Math.min(H * 0.12f, W * 0.06f), W * 0.49f,
                        ICE, Paint.Align.LEFT, true, 0.06f, 0xAA040A1C);
                textFit(c, t, t.contactsGranted ? "通讯录为空" : "去授权通讯录", tx, H * 0.68f,
                        Math.max(8f, Math.min(H * 0.07f, W * 0.034f)), W * 0.49f,
                        MIST, Paint.Align.LEFT, false, 0.10f, 0);
            } else {
                int n = Math.min(3, t.contactRows.length);
                float rowH = H * 0.20f;
                float y0 = H * 0.36f;
                for (int i = 0; i < n; i++) {
                    float by = y0 + i * rowH;
                    sparkle(c, t, tx + Math.max(3f, H * 0.024f), by - Math.max(2f, H * 0.02f),
                            Math.max(3f, H * 0.036f), 0xBFDCEBFF);
                    textFit(c, t, t.formatContact(t.contactRows[i], true), tx + Math.max(11f, H * 0.085f), by,
                            Math.max(8f, Math.min(H * 0.082f, W * 0.040f)), W * 0.47f,
                            i == 0 ? ICE : MIST, Paint.Align.LEFT, false, 0.04f, 0);
                    if (i < n - 1) {
                        t.rnPaint.setStyle(Paint.Style.FILL);
                        t.rnPaint.setShader(null);
                        t.rnPaint.setColor(0x267FB8F0);
                        c.drawRect(tx, by + H * 0.058f, W - pad, by + H * 0.058f + Math.max(1f, t.dens * 0.6f), t.rnPaint);
                    }
                }
            }
            resetPaints(t);
        }

        private static void drawPicRound(Canvas c, TileView t, Bitmap b, float x, float y, float w, float h, float rad) {
            if (b == null || b.isRecycled()) return;
            t.rnPath.reset();
            t.rnPath.addRoundRect(x, y, x + w, y + h, rad, rad, Path.Direction.CW);
            int sv = c.save();
            c.clipPath(t.rnPath);
            t.drawCoverImg(c, b, x, y, w, h);
            c.restoreToCount(sv);
            t.rnStroke.setStyle(Paint.Style.STROKE);
            t.rnStroke.setShader(null);
            t.rnStroke.setColor(0x669DC6F5);
            t.rnStroke.setStrokeWidth(Math.max(1f, t.dens * 0.8f));
            c.drawRoundRect(x, y, x + w, y + h, rad, rad, t.rnStroke);
        }

        private static void drawGallery(Canvas c, TileView t) {
            Bitmap[] pics = t.galleryPics;
            if (pics == null || pics.length == 0) {
                drawGlyphTile(c, t, "图库", "GALLERY", 9);
                return;
            }
            float W = t.getWidth(), H = t.getHeight();
            float d = t.dens;
            if (t.sz == SZ_SMALL) {
                float in = W * 0.075f, rr = W * 0.075f;
                drawPicRound(c, t, pics[0], in, in, W - in * 2f, H - in * 2f, rr);
            } else if (t.sz == SZ_MEDIUM) {
                float pad = W * 0.075f, gap = W * 0.028f;
                float cw = (W - pad * 2f - gap) / 2f, ch = (H - pad * 2f - gap) / 2f;
                int n = Math.min(4, pics.length);
                for (int i = 0; i < n; i++) {
                    float x = pad + (i % 2) * (cw + gap);
                    float y = pad + (i / 2) * (ch + gap);
                    drawPicRound(c, t, pics[i], x, y, cw, ch, W * 0.055f);
                }
            } else {
                float pad = W * 0.045f, gap = W * 0.018f;
                float bigW = W * 0.56f - pad;
                drawPicRound(c, t, pics[0], pad, pad, bigW, H - pad * 2f, W * 0.045f);
                float rx = pad + bigW + gap;
                float rw = W - pad - rx;
                int n = Math.min(3, pics.length - 1);
                if (n > 0) {
                    float th = (H - pad * 2f - gap * (n - 1)) / n;
                    for (int i = 0; i < n; i++) {
                        drawPicRound(c, t, pics[i + 1], rx, pad + i * (th + gap), rw, th, W * 0.035f);
                    }
                }
            }
            resetPaints(t);
        }

        // ---------- 电量 ----------
        private static void moonBattery(Canvas c, TileView t, float cx, float cy, float r, float pct, boolean charging) {
            float phase = t.designPhase;
            moonDisc(c, t, cx, cy, r, phase, false);
            Paint p = t.rnPaint, s = t.rnStroke;
            float pr = r * 1.18f;
            s.setStyle(Paint.Style.STROKE);
            s.setShader(null);
            s.setStrokeCap(Paint.Cap.ROUND);
            // 朔望刻度：28 枚小刻度环，随电量逐枚点亮（7 的倍数加长，对应月相四分）
            int lit = Math.round(28 * pct / 100f);
            for (int i = 0; i < 28; i++) {
                double ta = Math.toRadians(-90f + i * (360f / 28f));
                float ca = (float) Math.cos(ta), sa = (float) Math.sin(ta);
                float t1 = pr - r * 0.130f, t2 = pr - r * 0.050f;
                s.setColor(i < lit ? (charging ? 0x99FFEAB8 : 0x8CDCEBFF) : 0x2E7FB8F0);
                s.setStrokeWidth(Math.max(1f, r * (i % 7 == 0 ? 0.048f : 0.030f)));
                c.drawLine(cx + ca * t1, cy + sa * t1, cx + ca * t2, cy + sa * t2, s);
            }
            // 月轮主环
            s.setColor(0x387FA9E6);
            s.setStrokeWidth(Math.max(1.4f, r * 0.060f));
            c.drawCircle(cx, cy, pr, s);
            int sv = c.save();
            t.rnRect.set(cx - pr, cy - pr, cx + pr, cy + pr);
            s.setColor(charging ? 0xFFFFEFC2 : 0xFFDCEBFF);
            s.setShadowLayer(Math.max(3f, r * 0.16f), 0f, 0f, charging ? 0x88FFD98A : 0xAA7FB8F0);
            s.setStrokeWidth(Math.max(1.6f, r * 0.085f));
            if (pct > 0.3f) c.drawArc(t.rnRect, -90f, 360f * pct / 100f, false, s);
            s.clearShadowLayer();
            // 进度端点星芒
            double a = Math.toRadians(-90f + 360f * pct / 100f);
            float ex = cx + (float) Math.cos(a) * pr;
            float ey = cy + (float) Math.sin(a) * pr;
            p.setStyle(Paint.Style.FILL);
            p.setShader(null);
            p.setColor(charging ? 0xFFFFF3C4 : 0xFFEAF3FF);
            c.drawCircle(ex, ey, Math.max(2f, r * 0.08f), p);
            c.restoreToCount(sv);
            sparkle(c, t, ex, ey, r * 0.20f, 0xFFFFFFFF);
            // 月珠中央百分比（银白字，贴在空月珠上）
            String ps = Math.round(pct) + "%";
            textFit(c, t, ps, cx, cy + r * 0.24f, r * 0.70f, r * 1.22f, ICE, Paint.Align.CENTER, true, 0f, 0xCC040A1C);
            resetPaints(t);
        }

        private static void drawBattery(Canvas c, TileView t) {
            float W = t.getWidth(), H = t.getHeight();
            String raw = t.big == null ? "" : t.big.replace("%", "").trim();
            float pct = 0f;
            try { pct = Float.parseFloat(raw); } catch (Exception ignored) { Logs.once("TileView.java:8356", ignored); }
            pct = Math.max(0f, Math.min(100f, pct));
            boolean charging = t.small != null && (t.small.contains("充") || t.small.toLowerCase(java.util.Locale.US).contains("charg"));
            float phase = t.designPhase;
            if (t.sz == SZ_SMALL) {
                sectionLabel(c, t, W * 0.11f, H * 0.18f, "电量", null, Math.max(7f, W * 0.075f));
                moonBattery(c, t, W * 0.5f, H * 0.525f, Math.min(W, H) * 0.285f, pct, charging);
                if (charging) sparkle(c, t, W * 0.82f, H * 0.22f, W * 0.034f, 0xFFFFF3C4);
                resetPaints(t);
                return;
            }
            float pad = W * 0.07f;
            float labelSize = Math.max(8f, Math.min(W * 0.040f, H * 0.045f));
            sectionLabel(c, t, pad, H * 0.13f, "电量", charging ? "CHARGING" : "BATTERY", labelSize);
            if (charging) {
                text(c, t, "充电中", W - pad, H * 0.13f, Math.max(7.5f, labelSize * 0.92f),
                        0xFFFFE8B0, Paint.Align.RIGHT, true, 0.08f, 0);
            } else if (t.small != null && !t.small.isEmpty() && !"电池".equals(t.small)) {
                textFit(c, t, t.small, W - pad, H * 0.13f, Math.max(7.5f, labelSize * 0.90f), W * 0.44f,
                        MIST, Paint.Align.RIGHT, false, 0.06f, 0);
            }
            if (t.sz == SZ_WIDE) {
                float r = Math.min(H * 0.30f, W * 0.15f);
                float cx = W * 0.235f, cy = H * 0.50f;
                moonBattery(c, t, cx, cy, r, pct, charging);
                float tx = W * 0.425f;
                String num = String.valueOf(Math.round(pct));
                TextPaint tp = t.rnText;
                tp.setShader(null);
                tp.setTypeface(SERIF);
                tp.setTextSize(Math.max(12f, H * 0.52f));
                tp.setTextAlign(Paint.Align.LEFT);
                tp.setLetterSpacing(0.02f);
                tp.setColor(ICE);
                tp.setShadowLayer(Math.max(2f, H * 0.018f), 0f, Math.max(1f, H * 0.006f), 0xCC040A1C);
                float nw = tp.measureText(num);
                float maxW = W * 0.32f;
                if (nw > maxW && nw > 0f) {
                    tp.setTextSize(tp.getTextSize() * maxW / nw);
                    nw = tp.measureText(num);
                }
                float ts = tp.getTextSize();
                c.drawText(num, tx, H * 0.62f, tp);
                tp.setTextSize(ts * 0.34f);
                tp.setColor(MIST);
                tp.setLetterSpacing(0.04f);
                tp.clearShadowLayer();
                c.drawText("%", tx + nw + W * 0.012f, H * 0.62f, tp);
                tp.setLetterSpacing(0f);
                tp.setTextAlign(Paint.Align.LEFT);
                t.rnPaint.setStyle(Paint.Style.FILL);
                t.rnPaint.setShader(new LinearGradient(tx, 0, W * 0.92f, 0,
                        new int[]{0x997FB8F0, 0x227FB8F0, 0x007FB8F0},
                        new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP));
                c.drawRect(tx, H * 0.715f, W * 0.92f, H * 0.715f + Math.max(1f, t.dens * 0.75f), t.rnPaint);
                t.rnPaint.setShader(null);
                String st = charging ? "潮汐充电中" : ((t.small == null || t.small.isEmpty() || "电池".equals(t.small)) ? "月相电量" : t.small);
                textFit(c, t, st, tx, H * 0.82f, Math.max(8f, Math.min(H * 0.085f, W * 0.036f)), W * 0.49f,
                        charging ? 0xFFFFE8B0 : MIST, Paint.Align.LEFT, true, 0.08f, 0);
                sparkle(c, t, tx + Math.max(6f, H * 0.03f), H * 0.90f, Math.max(3f, H * 0.036f), 0xBFDCEBFF);
            } else {
                float r = Math.min(W, H) * 0.265f;
                float cx = W * 0.5f, cy = H * 0.515f;
                moonBattery(c, t, cx, cy, r, pct, charging);
                if (charging) sparkle(c, t, W * 0.83f, H * 0.22f, W * 0.030f, 0xFFFFF3C4);
            }
            resetPaints(t);
        }

        // ---------- 内容分派 ----------
        static void drawContent(Canvas c, TileView t) {
            resetPaints(t);
            if (t.widgetOnBack && t.widgetView != null && t.showBack) return;
            if (t.kind == KIND_VPN) { t.drawVpn(c); resetPaints(t); return; }
            boolean playerFront = t.kind == KIND_APP && t.nowPlaying && !t.showBack && !t.editingMode;
            if (t.design != DESIGN_NONE && !t.showBack && !playerFront) {
                drawDesign(c, t);
                resetPaints(t);
                return;
            }
            if (t.kind == KIND_CLOCK && t.showBack && !t.editingMode && t.design == DESIGN_CLOCK) {
                t.drawDesignClockBack(c);
                resetPaints(t);
                return;
            }
            if (t.design == DESIGN_WEATHER && t.showBack && !t.editingMode) {
                t.drawDesignWeatherBack(c);
                resetPaints(t);
                return;
            }
            if (t.kind == KIND_BATTERY && !t.showBack) {
                drawBattery(c, t);
                resetPaints(t);
                return;
            }
            if (t.kind == KIND_APP) {
                if (t.showBack && (!t.backTitle.isEmpty() || t.backUnread || t.backShipping || t.backMedia)) {
                    t.drawBackPanel(c);
                    resetPaints(t);
                    return;
                }
                if (playerFront) { t.drawPlayerUI(c); resetPaints(t); return; }
                drawApp(c, t);
                resetPaints(t);
                return;
            }
            if (t.kind == KIND_MORE) {
                drawMore(c, t);
                resetPaints(t);
                return;
            }
            if (t.sz != SZ_SMALL) t.drawName(c);
            resetPaints(t);
        }
    }
}

