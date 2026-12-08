package com.dsh.tdsh;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * 开屏动画 —— <b>Orbital Precision</b>（极简流体光环与脉冲启动动效）。
 *
 * <p>纯 Canvas 绘制、零解码、零帧序列，APK 不增体积；所有几何都在 dp 坐标里算，
 * 任意宽高比都不会被裁切或拉伸（旧版那套 360x780 设计稿等比裁剪已经拿掉）。
 *
 * <h2>四段编排</h2>
 * <pre>
 *   Stage 1  0 – 450ms     核心点火：柔和径向辉光从 (cx,cy) 绽放，鲸鱼标 0.72 → 1.0 带轻微回弹
 *   Stage 2  300 – 1050ms  双环与字标：64dp 外环（12 道刻度）画入、52dp 内弧 SweepGradient 扫入、
 *                          TDSH + MOBILE RUNTIME 上滑 12dp 淡入
 *   Stage 3  1050ms → 就绪 低功耗呼吸等待：invalidate() 节流到 20fps，内弧 2.8s/圈缓掠、
 *                          辉光 0.08–0.16 呼吸，底部 HUD 追进度
 *   Stage 4  collapse()    收尾 380ms：60fps 全速，环外扩 1.0 → 1.28 并淡出，内容淡出缩小
 * </pre>
 *
 * <h2>为什么等待期要限帧</h2>
 * 这块开屏盖住的正是容器启动那 8~12 秒 —— node 加载几百个插件最吃 CPU 的时候。
 * 分镜 1.1 秒就播完了，后面每秒 60 次全屏重绘画的都是"几乎看不出差别"的帧。
 * 这里在 {@link #INTRO_MS} 之后把 {@code invalidate()} 节流到 {@link #WAIT_FRAME_MS}（约 20fps）：
 * 动画依然活着（内弧在走、辉光在呼吸，绝不"冻住"），但绘制开销砍掉约 2/3；
 * 收尾和开场仍是逐帧 60fps —— 用户真正盯着看的两段一点没降。
 *
 * <h2>零分配约定</h2>
 * 所有 {@link Paint}/{@link RectF}/{@link Path}/{@link Shader} 都是字段，
 * 只在 {@code onSizeChanged} 或主题切换时重建；{@code onDraw} 里不 new 任何对象，
 * 连百分比字符串都是启动期预生成的 {@link #PCT} 表。掉帧不会让动画错位 ——
 * 每一帧的状态都由 {@code SystemClock.uptimeMillis()} 独立求出。
 */
public class TdshSplashView extends View {

    // ═══════════════════════ 配色 ═══════════════════════
    private static final int DARK_BG = 0xFF04070A, DARK_INK = 0xFFFFFFFF, DARK_DIM = 0xFF8B95A5,
            DARK_ACCENT = 0xFF4D6BFE, DARK_ACCENT_2 = 0xFF38BDF8, DARK_TRACK = 0x1FFFFFFF;
    private static final int LIGHT_BG = 0xFFEDEEEA, LIGHT_INK = 0xFF0B0F14, LIGHT_DIM = 0xFF5A625F,
            LIGHT_ACCENT = 0xFF3B5BFF, LIGHT_ACCENT_2 = 0xFF0EA5E9, LIGHT_TRACK = 0x1A000000;

    private int cBG, cINK, cDIM, cACC, cACC2, cTRACK;

    /** DSH 内定主题覆盖：null = 跟随系统 uiMode。 */
    private volatile Boolean themeOverride = null;
    private volatile boolean lightMode = false;

    // ═══════════════════════ 时间轴（毫秒） ═══════════════════════
    /** 前奏结束：之后进入低功耗呼吸等待（限帧开始）。 */
    private static final long INTRO_MS = 1100L;
    /** 等待期的重绘间隔 —— 约 20fps。 */
    private static final long WAIT_FRAME_MS = 50L;
    /** 收尾时长：380ms，快而脆。 */
    private static final long COLLAPSE_MS = 380L;

    private static final float STAGE1_END = 450f;                     // 核心点火结束
    private static final float RING_IN_0 = 300f, RING_IN_1 = 900f;    // 外环画入
    private static final float ARC_IN_0 = 380f, ARC_IN_1 = 1000f;     // 内弧扫入
    private static final float LOCK_IN_0 = 500f, LOCK_IN_1 = 1050f;   // 字标上滑
    private static final float HUD_IN_0 = 620f, HUD_IN_1 = 1120f;     // 底部读数
    private static final float GLOW_IN_1 = 620f;                      // 辉光绽放到位

    /** 内弧公转周期：2.8s/圈。 */
    private static final float ORBIT_MS = 2800f;
    /** 辉光呼吸周期。 */
    private static final float BREATH_MS = 2600f;
    /** 进度条高光横扫周期。 */
    private static final float SHEEN_MS = 1600f;

    /** 时间下限：没有任何外部进度时，也按这条曲线在 9 秒内爬到 0.92。 */
    private static final float FLOOR_MS = 9000f;
    private static final float FLOOR_CAP = 0.92f;

    private static final float TWO_PI = (float) (Math.PI * 2.0);

    /** 内弧扫过的角度：与 SweepGradient 前 0.34 圈的色标严格对齐。 */
    private static final float ARC_SWEEP = 122f;
    /** 12 道刻度。 */
    private static final int TICKS = 12;

    private static final String TITLE = "TDSH";
    private static final String SUBTITLE = "MOBILE RUNTIME";
    private static final String DEFAULT_STATUS = "正在初始化运行环境…";

    /** 百分比表：00% … 100%。预生成，避免 onDraw 里 String.format。 */
    private static final String[] PCT = new String[101];
    static {
        for (int i = 0; i <= 100; i++) {
            PCT[i] = (i > 9 ? Integer.toString(i) : "0" + i) + "%";
        }
    }

    // ═══════════════════════ 度量 ═══════════════════════
    private float density = 2f, scaled = 2f;

    /** 尺寸 / 位置（px），只在 layoutMetrics() 里算。 */
    private int vw, vh;
    private float cx, cy;
    private float emblemH, ringR, arcR, hairW, arcW;
    private float tickGap, tickLen;
    private float titleBaseY, subBaseY;
    private float hudY, hudPad, barTop, barH, barHalf;
    private float glowR, sheenW;
    private final float[] tickUx = new float[TICKS];
    private final float[] tickUy = new float[TICKS];

    // ═══════════════════════ 画笔 / 几何（全部复用） ═══════════════════════
    private final Paint pGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pRing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pArc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pSheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pMark = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG
            | Paint.DITHER_FLAG);
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint pMono = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint pFb = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF rTmp = new RectF();
    private final RectF rRing = new RectF();
    /** 内弧在"已平移到圆心"的局部坐标系里的包围盒。 */
    private final RectF rArcLocal = new RectF();
    private final Path fbPath = new Path();

    private Typeface tfBold, tfMono;
    private ColorFilter invertFilter;

    /** 着色器只在尺寸 / 主题变化时重建。 */
    private RadialGradient shGlow;
    private SweepGradient shArc;
    private LinearGradient shBar;
    private LinearGradient shSheen;

    // ═══════════════════════ 位图 ═══════════════════════
    private Bitmap whale;
    private boolean whaleTried;
    /** 鲸鱼标的宽高比（加载后按真实像素算，兜底用官方 512x377）。 */
    private float whaleAR = 512f / 377f;

    // ═══════════════════════ 运行状态 ═══════════════════════
    private long startAt;
    private long lastFrameAt;
    private long lastDrawAt;
    private ValueAnimator anim;
    private volatile boolean ticking = false;
    /** 已收掉 / 作废：不再绘制、不再请求重绘。 */
    private volatile boolean stopped = false;

    private volatile float progress = 0f;
    private volatile boolean external = false;
    private volatile String status = null;

    /** 进度条实际显示的进度（平滑追赶 target，单调不回退）。 */
    private float shownProgress = 0f;

    private volatile boolean collapsing = false;
    private volatile boolean collapseDone = false;
    private volatile long collapseStart = 0L;
    private volatile Runnable collapseCb;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable collapseWatchdog = this::finishCollapse;

    /** 逐帧心跳：只负责"要不要 invalidate"，画什么完全由时间算出。 */
    private final ValueAnimator.AnimatorUpdateListener frameListener = a -> {
        if (stopped) return;
        final long now = SystemClock.uptimeMillis();
        if (collapsing) {
            if (now - collapseStart >= COLLAPSE_MS) {
                finishCollapse();
                return;
            }
            lastFrameAt = now;
            invalidate();                                  // 收尾：不节流，60fps 全速
            return;
        }
        if (now - startAt < INTRO_MS) {
            lastFrameAt = now;
            invalidate();                                  // 前奏：同样 60fps
            return;
        }
        if (now - lastFrameAt < WAIT_FRAME_MS) return;      // 等待期：约 20fps
        lastFrameAt = now;
        invalidate();
    };

    // ═══════════════════════ 构造 ═══════════════════════

    public TdshSplashView(Context c) { super(c); init(); }

    public TdshSplashView(Context c, AttributeSet a) { super(c, a); init(); }

    private void init() {
        final DisplayMetrics dm = getResources().getDisplayMetrics();
        density = dm.density <= 0f ? 1f : dm.density;
        // 不用 dm.scaledDensity：API 34 起已废弃。fontScale 等价且不产生 lint 警告。
        final float fs = getResources().getConfiguration().fontScale;
        scaled = fs > 0f ? density * fs : density;

        tfBold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);
        tfMono = Typeface.MONOSPACE;

        // 浅色主题把白色鲸鱼标反相成墨色（同一个位图 + 一个 ColorFilter，不额外占内存）
        invertFilter = new ColorMatrixColorFilter(new ColorMatrix(new float[]{
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f,
        }));

        pGlow.setStyle(Paint.Style.FILL);
        pGlow.setDither(true);
        pRing.setStyle(Paint.Style.STROKE);
        pArc.setStyle(Paint.Style.STROKE);
        pArc.setStrokeCap(Paint.Cap.ROUND);
        pTick.setStyle(Paint.Style.STROKE);
        pTick.setStrokeCap(Paint.Cap.BUTT);
        pBar.setStyle(Paint.Style.FILL);
        pSheen.setStyle(Paint.Style.FILL);
        pText.setTextAlign(Paint.Align.LEFT);
        pMono.setTextAlign(Paint.Align.LEFT);
        pFb.setStyle(Paint.Style.STROKE);

        buildFallbackPath();
        loadWhale();
        applyTheme();

        setClickable(true);
        setFocusable(false);
        startAt = SystemClock.uptimeMillis();
        startTicker();
    }

    // ═══════════════════════ 主题 ═══════════════════════

    /**
     * 告知"DSH 内定的主题是浅色还是深色"。
     *
     * <p>优先级：<b>DSH 内定 &gt; 系统 uiMode</b> —— 两者可以相反（真机实测过系统 dark、DSH light）。
     */
    public void setLightTheme(boolean light) {
        themeOverride = light;
        // 主线程上直接生效：MainActivity 是在 addView 之前调的，
        // 若只 post，第一帧会先按系统主题画一次 —— 那一帧就是肉眼可见的闪。
        if (Looper.myLooper() == Looper.getMainLooper()) {
            applyTheme();
            rebuildShaders();
            invalidate();
        } else {
            post(() -> {
                applyTheme();
                rebuildShaders();
                invalidate();
            });
        }
    }

    private void applyTheme() {
        final int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        lightMode = themeOverride != null ? themeOverride : (mode == Configuration.UI_MODE_NIGHT_NO);

        cBG = lightMode ? LIGHT_BG : DARK_BG;
        cINK = lightMode ? LIGHT_INK : DARK_INK;
        cDIM = lightMode ? LIGHT_DIM : DARK_DIM;
        cACC = lightMode ? LIGHT_ACCENT : DARK_ACCENT;
        cACC2 = lightMode ? LIGHT_ACCENT_2 : DARK_ACCENT_2;
        cTRACK = lightMode ? LIGHT_TRACK : DARK_TRACK;

        pMark.setColorFilter(lightMode ? invertFilter : null);
        setBackgroundColor(cBG);
    }

    @Override
    protected void onConfigurationChanged(Configuration cfg) {
        super.onConfigurationChanged(cfg);
        applyTheme();
        rebuildShaders();
        invalidate();
    }

    // ═══════════════════════ 尺寸 / 布局 ═══════════════════════

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        layoutMetrics(w, h);
    }

    /**
     * 把全部 dp 度量换算成当前屏幕的像素坐标。
     *
     * <p>完全没有固定画幅：圆心 {@code (w*0.5, h*0.43)}，HUD 锚在 {@code h*0.78}，
     * 于是窄屏、宽屏、平板、横屏都只影响间距，不会出现旧版那种"裁掉一半 / 拉变形"。
     */
    private void layoutMetrics(int w, int h) {
        vw = w;
        vh = h;

        cx = w * 0.5f;
        cy = h * 0.43f;

        ringR = dp(64f);
        arcR = dp(52f);
        emblemH = dp(58f);
        hairW = Math.max(1f, dp(1f));
        arcW = dp(2.2f);
        tickGap = dp(5f);
        tickLen = dp(5f);

        titleBaseY = cy + ringR + dp(40f);
        subBaseY = titleBaseY + dp(17f);

        hudPad = dp(36f);
        // 底部读数：主锚点 h*0.78；小屏时至少让字标与进度条之间留出呼吸
        hudY = Math.max(h * 0.78f, subBaseY + dp(52f));
        barH = Math.max(2f, dp(3f));
        barHalf = barH * 0.5f;
        barTop = hudY + dp(15f);

        glowR = dp(128f);
        sheenW = dp(52f);

        for (int i = 0; i < TICKS; i++) {
            final double a = Math.toRadians(-90.0 + i * (360.0 / TICKS));
            tickUx[i] = (float) Math.cos(a);
            tickUy[i] = (float) Math.sin(a);
        }
        rebuildShaders();
    }

    /** 着色器重建：只在尺寸变化 / 主题变化时调用（onDraw 里绝不 new）。 */
    private void rebuildShaders() {
        if (vw <= 0 || vh <= 0 || cx <= 0f || glowR <= 0f) return;

        // ① 环境辉光：色心取 ACCENT_2，中段偏 ACCENT，最外完全透明
        final int gClear = cACC2 & 0x00FFFFFF;
        final int gMid = (cACC & 0x00FFFFFF) | 0x88000000;
        shGlow = new RadialGradient(cx, cy, glowR,
                new int[]{cACC2, gMid, gClear},
                new float[]{0f, 0.46f, 1f},
                Shader.TileMode.CLAMP);
        pGlow.setShader(shGlow);

        /*
         * ② 内弧：SweepGradient 以圆心（局部坐标 0,0）为极点在 0→0.34 圈内
         *    透明 → ACCENT → ACCENT_2 → 透明。画弧时 canvas 先平移到圆心再旋转，
         *    着色器跟着 CTM 一起转，所以渐变的"头部"永远咬在弧的尖端上。
         */
        // 注意：只用 4 参构造器。带 TileMode 的那一版是 API 31 才加的，minSdk 24 会 NoSuchMethodError。
        shArc = new SweepGradient(0f, 0f,
                new int[]{cACC & 0x00FFFFFF, cACC, cACC2, cACC2 & 0x00FFFFFF, cACC2 & 0x00FFFFFF},
                new float[]{0f, 0.13f, 0.26f, 0.34f, 1f});
        pArc.setShader(shArc);

        // ③ 进度胶囊填充：ACCENT → ACCENT_2 横向
        final float x0 = hudPad;
        final float x1 = Math.max(hudPad + 1f, vw - hudPad);
        shBar = new LinearGradient(x0, 0f, x1, 0f, cACC, cACC2, Shader.TileMode.CLAMP);

        // ④ 行进高光：一段柔和白光，靠 canvas 平移在胶囊里扫过
        shSheen = new LinearGradient(0f, 0f, Math.max(1f, sheenW), 0f,
                new int[]{0x00FFFFFF, 0x59FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.5f, 1f},
                Shader.TileMode.CLAMP);
        pSheen.setShader(shSheen);
    }

    // ═══════════════════════ 生命周期 ═══════════════════════

    /**
     * 停掉心跳、释放鲸鱼位图。<b>幂等</b>。
     *
     * <p>若此时收尾还没播完，立刻兑现 {@code onDone} —— 外部的揭幕逻辑绝不能因为
     * "开屏被提前收掉"而永远等不到回调。
     */
    public void stopAnimating() {
        stopped = true;
        cancelTicker();
        ui.removeCallbacks(collapseWatchdog);
        if (collapseCb != null) finishCollapse();
        recycleWhale();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimating();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility != View.VISIBLE) stopAnimating();
    }

    private void recycleWhale() {
        final Bitmap b = whale;
        whale = null;
        if (b != null) {
            try {
                if (!b.isRecycled()) b.recycle();
            } catch (Throwable ignore) { }
        }
    }

    private void startTicker() {
        if (stopped || anim != null) return;
        final ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(1000L);
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.setInterpolator(new LinearInterpolator());
        a.addUpdateListener(frameListener);
        anim = a;
        try {
            a.start();
            ticking = true;
        } catch (Throwable t) {
            anim = null;
            ticking = false;
        }
    }

    private void cancelTicker() {
        ticking = false;
        final ValueAnimator a = anim;
        anim = null;
        if (a != null) {
            try {
                a.removeAllUpdateListeners();
                a.cancel();
            } catch (Throwable ignore) { }
        }
    }

    // ═══════════════════════ 对外 API ═══════════════════════

    /** 外部上报<b>真实加载进度</b>（0..1）。 */
    public void setProgress(float v) {
        external = true;
        progress = clamp(v);
        postInvalidateOnAnimation();
    }

    public void setStatus(String s) {
        status = s;
        postInvalidateOnAnimation();
    }

    /**
     * 收尾：环外扩淡出、内容缩小消失，{@link #COLLAPSE_MS} 之后回调 {@code onDone}。
     *
     * <p><b>到点必调、且只调一次</b>：三条独立路径（心跳、{@link #collapseWatchdog}、
     * {@link #stopAnimating()}）都收敛到 {@link #finishCollapse()}，靠 {@link #collapseDone} 去重。
     */
    public void collapse(Runnable onDone) {
        if (collapseDone) {                     // 已经收完：直接兑现，绝不让外部空等
            if (onDone != null) postOrMain(onDone);
            return;
        }
        final Runnable prev = collapseCb;
        if (prev != null && prev != onDone) {
            // 极端情况被连调两次：两个回调都要跑到
            collapseCb = () -> {
                try {
                    prev.run();
                } finally {
                    if (onDone != null) onDone.run();
                }
            };
        } else {
            collapseCb = onDone;
        }
        collapsing = true;
        collapseStart = SystemClock.uptimeMillis();
        shownProgress = 1f;                     // 进度瞬间补满
        startTicker();
        ui.removeCallbacks(collapseWatchdog);
        ui.postDelayed(collapseWatchdog, COLLAPSE_MS + 60L);
        postInvalidateOnAnimation();
    }

    /** 收尾完成：停心跳、兑现回调（幂等）。 */
    private void finishCollapse() {
        if (collapseDone) return;
        collapseDone = true;
        collapsing = false;
        stopped = true;
        cancelTicker();
        ui.removeCallbacks(collapseWatchdog);
        final Runnable cb = collapseCb;
        collapseCb = null;
        if (cb != null) postOrMain(cb);         // 保证回调落在 UI 线程
    }

    /** {@code View.post} 在未 attach 时只会排队；这里再兜一层主线程 Handler。 */
    private void postOrMain(Runnable r) {
        if (r == null) return;
        if (!post(r)) ui.post(r);
    }

    // ═══════════════════════ 数学小工具 ═══════════════════════

    private static float clamp(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }

    private static float seg(float t, float a, float b) {
        if (b <= a) return t >= b ? 1f : 0f;
        return clamp((t - a) / (b - a));
    }

    private static float easeOutCubic(float v) {
        v = clamp(v);
        final float u = 1f - v;
        return 1f - u * u * u;
    }

    private static float easeInOutCubic(float v) {
        v = clamp(v);
        return v < 0.5f
                ? 4f * v * v * v
                : 1f - (float) Math.pow(-2f * v + 2f, 3f) * 0.5f;
    }

    /**
     * 轻微回弹：0 → 1，中后段过冲约 9%，末端精确收敛到 1（"subtle spring"）。
     *
     * <p>直接套 easeOutBack 会把起点拉到 0.6（曲线不过原点），所以这里用
     * "缓出 × 一个只在两端为 0 的正弦鼓包"：起点 0、终点 1 严格成立，
     * 中间多出一点点过冲再收回来 —— 那才有"落位"的手感。
     */
    private static float spring(float v) {
        v = clamp(v);
        if (v <= 0f) return 0f;
        if (v >= 1f) return 1f;
        final float s = easeOutCubic(v);
        final float hump = (float) Math.sin(Math.PI * v);
        return s * (1f + 0.09f * hump);
    }

    private float dp(float v) { return v * density; }

    private float sp(float v) { return v * scaled; }

    // ═══════════════════════ 进度 ═══════════════════════

    /**
     * 这一帧"该走到哪"。
     *
     * <p>时间下限（9 秒爬到 0.92）保证画面永不发死，真实进度可以超过它；
     * 外部明确报到 0.99 以上、或正在收尾时直接补满。
     */
    private float progressTarget(long now) {
        if (collapsing) return 1f;
        final float real = external ? clamp(progress) : 0f;
        if (external && real >= 0.99f) return 1f;
        final float byTime = FLOOR_CAP * easeOutCubic(clamp((now - startAt) / FLOOR_MS));
        return Math.max(byTime, real);
    }

    // ═══════════════════════ 主绘制 ═══════════════════════

    @Override
    protected void onDraw(Canvas cv) {
        if (stopped) return;
        final int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (w != vw || h != vh || cx <= 0f) layoutMetrics(w, h);   // 兜底（正常由 onSizeChanged 触发）

        final long now = SystemClock.uptimeMillis();
        if (collapsing && now - collapseStart >= COLLAPSE_MS) {
            finishCollapse();
            return;
        }

        cv.drawColor(cBG);                     // 底色先铺满：与 MainActivity 同色系，零白闪

        // ── 时间与收尾包络 ──
        final float ms = collapsing ? (float) INTRO_MS : (float) (now - startAt);
        final float col = collapsing ? clamp((now - collapseStart) / (float) COLLAPSE_MS) : 0f;
        final float colE = easeOutCubic(col);
        final float outA = 1f - colE;          // 内容整体退场
        final float ringS = 1f + 0.28f * colE; // 环向外扩张 1.0 → 1.28

        // ── 进度（平滑追赶，帧率无关） ──
        final float dtRaw = lastDrawAt == 0L ? 16f : (float) (now - lastDrawAt);
        lastDrawAt = now;
        final float k = 1f - (float) Math.exp(-Math.max(0f, Math.min(120f, dtRaw)) / 170f);
        if (collapsing) {
            shownProgress = 1f;
        } else {
            shownProgress += (progressTarget(now) - shownProgress) * k;
            if (shownProgress < 0f) shownProgress = 0f;
            if (shownProgress > 1f) shownProgress = 1f;
        }

        // ── Stage 1：核心点火 ──
        final float s1 = easeOutCubic(seg(ms, 0f, STAGE1_END));

        // ── 环境辉光：绽放 + 呼吸 0.08–0.16 ──
        final float breath = 0.5f + 0.5f * (float) Math.sin((ms - INTRO_MS) / BREATH_MS * TWO_PI);
        final float glowA = (0.08f + 0.08f * breath) * easeOutCubic(seg(ms, 0f, GLOW_IN_1)) * outA;
        if (glowA > 0.003f && shGlow != null) {
            pGlow.setAlpha((int) (255f * glowA));
            cv.drawCircle(cx, cy, glowR, pGlow);
        }

        // ── Stage 2：外环（发丝线 + 12 刻度） ──
        final float ringIn = easeInOutCubic(seg(ms, RING_IN_0, RING_IN_1));
        final float rr = ringR * ringS;
        if (ringIn > 0.004f) {
            rRing.set(cx - rr, cy - rr, cx + rr, cy + rr);
            pRing.setColor(cDIM);
            pRing.setStrokeWidth(hairW);
            pRing.setAlpha((int) (255f * 0.55f * ringIn * outA));
            cv.drawArc(rRing, -90f, 360f * ringIn, false, pRing);
        }

        final float tickIn = seg(ms, RING_IN_0 + 40f, RING_IN_1 + 90f);
        if (tickIn > 0.004f) {
            pTick.setColor(cDIM);
            pTick.setStrokeWidth(hairW);
            final float r0 = (ringR + tickGap) * ringS;
            for (int i = 0; i < TICKS; i++) {
                final float a = clamp(tickIn * TICKS - i);
                if (a <= 0.004f) continue;
                pTick.setAlpha((int) (255f * 0.85f * a * outA));
                final float r1 = r0 + tickLen * (0.55f + 0.45f * a);
                cv.drawLine(cx + tickUx[i] * r0, cy + tickUy[i] * r0,
                        cx + tickUx[i] * r1, cy + tickUy[i] * r1, pTick);
            }
        }

        // ── Stage 2/3：内弧扫入 → 持续公转 2.8s/圈 ──
        final float arcIn = easeOutCubic(seg(ms, ARC_IN_0, ARC_IN_1));
        if (arcIn > 0.004f) {
            final float ar = arcR * ringS;
            rArcLocal.set(-ar, -ar, ar, ar);
            pArc.setStrokeWidth(arcW);
            pArc.setAlpha((int) (255f * arcIn * outA));
            if (shArc == null) pArc.setColor(cACC);
            final float orbit = ((ms / ORBIT_MS) * 360f) % 360f;
            cv.save();
            cv.translate(cx, cy);
            cv.rotate(orbit);
            cv.drawArc(rArcLocal, 0f, ARC_SWEEP * arcIn, false, pArc);
            cv.restore();
        }

        // ── Stage 1：鲸鱼标 0.72 → 1.0 ──
        final float emA = s1 * outA;
        if (emA > 0.004f) {
            final float scale = (0.72f + 0.28f * spring(s1)) * (1f - 0.12f * colE);
            final float eh = emblemH * scale;
            final float ew = eh * whaleAR;
            pMark.setAlpha((int) (255f * emA));
            if (whale != null && !whale.isRecycled()) {
                rTmp.set(cx - ew * 0.5f, cy - eh * 0.5f, cx + ew * 0.5f, cy + eh * 0.5f);
                cv.drawBitmap(whale, null, rTmp, pMark);
            } else {
                drawFallbackMark(cv, cx, cy, eh, emA);
            }
        }

        // ── Stage 2：TDSH + MOBILE RUNTIME（上滑 12dp 淡入） ──
        final float lk = easeOutCubic(seg(ms, LOCK_IN_0, LOCK_IN_1));
        if (lk > 0.004f) {
            final float lkA = lk * outA;
            final float dy = (1f - lk) * dp(12f);

            pText.setTypeface(tfBold);
            pText.setTextSize(sp(27f));
            pText.setLetterSpacing(0.16f);
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setColor(cINK);
            pText.setAlpha((int) (255f * lkA));
            cv.drawText(TITLE, cx, titleBaseY + dy, pText);

            pMono.setTypeface(tfMono);
            pMono.setTextSize(sp(9f));
            pMono.setLetterSpacing(0.34f);
            pMono.setTextAlign(Paint.Align.CENTER);
            pMono.setColor(cDIM);
            pMono.setAlpha((int) (255f * lkA * 0.95f));
            cv.drawText(SUBTITLE, cx, subBaseY + dy, pMono);
        }

        // ── Stage 3：底部 HUD ──
        final float hud = easeOutCubic(seg(ms, HUD_IN_0, HUD_IN_1));
        if (hud > 0.004f) {
            final float hudA = hud * outA;
            final float hudS = 1f - 0.10f * colE;
            cv.save();
            cv.scale(hudS, hudS, cx, hudY);

            // 百分比（等宽，右侧对齐）
            final int ip = Math.round(shownProgress * 100f);
            final String pct = PCT[ip < 0 ? 0 : (ip > 100 ? 100 : ip)];
            pMono.setTypeface(tfMono);
            pMono.setTextSize(sp(13f));
            pMono.setLetterSpacing(0.02f);
            pMono.setTextAlign(Paint.Align.RIGHT);
            pMono.setColor(cINK);
            pMono.setAlpha((int) (255f * hudA));
            cv.drawText(pct, w - hudPad, hudY, pMono);
            final float pctW = pMono.measureText(pct);

            // 左侧状态（超宽就裁切，绝不压到百分比）
            final String st = (status == null || status.length() == 0) ? DEFAULT_STATUS : status;
            pText.setTypeface(tfBold);
            pText.setTextSize(sp(13f));
            pText.setLetterSpacing(0f);
            pText.setTextAlign(Paint.Align.LEFT);
            pText.setColor(cDIM);
            pText.setAlpha((int) (255f * hudA));
            final float avail = (w - hudPad) - hudPad - pctW - dp(14f);
            if (avail > dp(24f)) {
                cv.save();
                cv.clipRect(hudPad, hudY - sp(18f), hudPad + avail, hudY + sp(8f));
                cv.drawText(st, hudPad, hudY, pText);
                cv.restore();
            }

            // 3dp 胶囊进度轨 + 渐变填充 + 行进高光
            final float barW = Math.max(1f, w - hudPad * 2f);
            final float fillW = barW * shownProgress;
            rTmp.set(hudPad, barTop, w - hudPad, barTop + barH);
            pBar.setShader(null);
            pBar.setColor(cTRACK);
            pBar.setAlpha((int) (255f * hudA));
            cv.drawRoundRect(rTmp, barHalf, barHalf, pBar);

            if (fillW > barHalf) {
                rTmp.set(hudPad, barTop, hudPad + fillW, barTop + barH);
                if (shBar != null) {
                    pBar.setShader(shBar);
                } else {
                    pBar.setColor(cACC);
                }
                pBar.setAlpha((int) (255f * hudA));
                cv.drawRoundRect(rTmp, barHalf, barHalf, pBar);

                if (shSheen != null) {
                    final float ph = (ms % SHEEN_MS) / SHEEN_MS;
                    final float sx = hudPad - sheenW + (barW + sheenW) * ph;
                    final int sa = (int) (110f * hudA);
                    if (sa > 2) {
                        pSheen.setAlpha(sa);
                        cv.save();
                        cv.clipRect(hudPad, barTop - dp(1f), hudPad + fillW, barTop + barH + dp(1f));
                        cv.translate(sx, barTop);
                        rTmp.set(0f, 0f, sheenW, barH);
                        cv.drawRect(rTmp, pSheen);
                        cv.restore();
                    }
                }
            }
            pBar.setShader(null);
            cv.restore();
        }
    }

    // ═══════════════════════ 鲸鱼标 ═══════════════════════

    /** 懒解码官方鲸鱼标；失败则不画位图、走几何兜底。 */
    private void loadWhale() {
        if (whale != null || whaleTried) return;
        whaleTried = true;
        try {
            final Bitmap src = BitmapFactory.decodeResource(getResources(), R.drawable.ic_whale_mark);
            if (src == null) return;
            whale = src;
            if (src.getHeight() > 0) whaleAR = src.getWidth() / (float) src.getHeight();
        } catch (Throwable t) {
            whale = null;
            android.util.Log.w("DSH_SPLASH", "鲸鱼标解码失败，改用几何标记", t);
        }
    }

    /** 几何兜底：同心环 + 一道正弦波 + 中心点（纯 Path，零分配）。 */
    private void drawFallbackMark(Canvas cv, float x, float y, float sizePx, float alpha) {
        if (sizePx < 6f) return;
        final int a = (int) (255f * clamp(alpha));
        if (a <= 2) return;
        final float strokeU = Math.max(0.004f, (1.3f * density) / sizePx);
        pFb.setColor(cINK);
        pFb.setAlpha(a);
        pFb.setStrokeWidth(strokeU);
        cv.save();
        cv.translate(x, y);
        cv.scale(sizePx, sizePx);
        pFb.setStyle(Paint.Style.STROKE);
        cv.drawCircle(0f, 0f, 0.34f, pFb);
        cv.drawPath(fbPath, pFb);
        pFb.setStyle(Paint.Style.FILL);
        cv.drawCircle(0f, 0f, 0.075f, pFb);
        cv.restore();
    }

    /** 单位坐标系里的正弦波（-0.42 … 0.42），只在 init 里构建一次。 */
    private void buildFallbackPath() {
        fbPath.reset();
        final int n = 60;
        fbPath.moveTo(-0.42f, 0f);
        for (int i = 1; i <= n; i++) {
            final float t = i / (float) n;
            final float px = -0.42f + 0.84f * t;
            final float py = 0.10f * (float) Math.sin(t * 3f * (float) Math.PI);
            fbPath.lineTo(px, py);
        }
    }
}
