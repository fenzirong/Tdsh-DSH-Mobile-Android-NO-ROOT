# ============================================================================
# DSH Mobile — R8 规则（AGP 8.10.1 / proguard-android-optimize.txt）
#
# 设计前提：**只收缩、不混淆**。
#   R8 三项能力（shrink / optimize / obfuscate）里我们只要前两项，
#   靠下面的 -dontobfuscate 把混淆彻底关掉。
#   因此本文件所有 -keep 规则都是"防误删"，而不是"防改名" —— 名字本来就一个都不变。
#
# 谁在读这个文件：
#   app/build.gradle → buildTypes.release.proguardFiles（'proguard-rules.pro'）
#   → 仅 release 变体生效；debug 变体 minifyEnabled=false，不经过 R8。
# ============================================================================


# ----------------------------------------------------------------------------
# 1) 关闭混淆 —— 本文件存在的根本原因
# ----------------------------------------------------------------------------
# WebView 的 addJavascriptInterface 是按"字符串 + 反射"找方法：
#   webView.addJavascriptInterface(new AppBridge(), "DshAndroid")
# 页面里 window.DshAndroid.xxx() 能否调到，取决于方法名与 Java 侧是否一致。
# 只要 R8 改一次名，注入的「API Key（本机）」和「📱 手机控制（本机）」
# 就会静默失效 —— 不报错、不崩溃，只是按了没反应，极难排查。
# 所以这里一刀切：全工程不混淆，体积收益交给 shrink 阶段去拿。
-dontobfuscate


# ----------------------------------------------------------------------------
# 2) 保留关键属性
# ----------------------------------------------------------------------------
# *Annotation*      @JavascriptInterface / @Keep 等注解本身要被保留，
#                   否则裁剪阶段看不到它们，下面第 4 节的 keep 规则会失效。
# Signature         泛型签名。抹掉后反射 getGenericParameterTypes() 会拿到裸类型。
# InnerClasses      内部类表。AppBridge 是 MainActivity 的内部类，缺了它会
#                   出现 NoSuchMethodError / IncompatibleClassChangeError。
# EnclosingMethod   匿名内部类归属信息，同上。
# LineNumberTable   崩溃栈可读性的唯一来源。去掉后线上堆栈全是 Unknown Source。
# SourceFile        同上，保留文件名。
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,LineNumberTable,SourceFile


# ----------------------------------------------------------------------------
# 3) 本 App 自身：整包保留
# ----------------------------------------------------------------------------
# 为什么不精细到 @JavascriptInterface 就够：
#   · AppBridge 有 23 个 @JavascriptInterface 方法（MainActivity 第 5236–5638 行），
#     逐个列举容易漏，漏一个就是"某个按钮没反应"这类最难查的 bug；
#   · Shizuku 的 UserService / AIDL 走 Binder 反射，类名必须原样；
#   · FileProvider 在 manifest 里按类名字符串注册，被裁掉就是启动即崩；
#   · 就这一个模块，整包 keep 的体积代价远小于踩坑概率。
-keep class com.dsh.tdsh.** { *; }


# ----------------------------------------------------------------------------
# 4) @JavascriptInterface 兜底
# ----------------------------------------------------------------------------
# 即使将来把 AppBridge 挪到 com.dsh.tdsh 之外的包，或引入第三方 WebView 桥，
# 这一条也保证：任何被 @android.webkit.JavascriptInterface 标注的方法都不被删除。
# 配合第 1 节的 -dontobfuscate，方法名同样原样保留 —— 双保险。
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}


# ----------------------------------------------------------------------------
# 5) 第三方库：按需保留
# ----------------------------------------------------------------------------
# --- Shizuku (dev.rikka.shizuku:api / :provider 13.1.5) ---
# 通过 ContentProvider 交付 binder，authority 与类名是硬编码字符串；
# 用户服务那侧还要按 AIDL 接口名做 Binder 事务，名字一变就断链。
-keep class rikka.shizuku.** { *; }

# --- androidx.core (1.13.1) ---
# 只用它的 FileProvider。它在 AndroidManifest 里按全限定类名注册，
# R8 看不到"字符串引用"，不 keep 会被判定为无用类删除 → 启动即 ClassNotFoundException。
-keep class androidx.core.content.FileProvider { *; }


# ----------------------------------------------------------------------------
# 6) 静音 commons-compress 的可选依赖告警
# ----------------------------------------------------------------------------
# commons-compress 1.26.2 用"编译期可选、运行时反射加载"支持一堆压缩算法。
# 我们只解 .tar.gz（gzip），其余一个都用不到，但 R8 分析阶段仍会读到它们的
# import 并报 "can't find referenced class"。
#
# 用 -dontwarn 而不是把包引进来：引进来反而让 APK 变大，与本次目标相反。
# -dontwarn 只消除**警告**，不阻止收缩 —— 这些类本来就该被裁掉。
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**
-dontwarn java.nio.file.**
-dontwarn javax.annotation.**

