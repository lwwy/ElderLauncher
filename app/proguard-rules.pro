# ===== 老人桌面 R8 规则 =====
# 保留行号信息：崩溃堆栈仍能定位到具体代码行（只留 SourceFile 不改写文件名）
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Application / Activity / Service / Receiver 由 AGP 依据 Manifest 自动 keep，
# 这里只对入口类做兜底，避免将来改 manifest 写法时被裁掉。
-keep class com.example.elderlauncher.core.ElderApp { *; }

# 第三方库（Material / AppCompat）都自带 consumer rules，无需重复声明。
-dontwarn org.jetbrains.annotations.**

# ===== TUICallKit / TRTC 反射所需（腾讯云官方要求，勿删） =====
# SDK 内部使用 Java 反射，相关类被混淆会导致 release 包通话功能异常。
# 不关闭 R8，仅按要求加入不混淆名单即可。
-keep class com.tencent.** { *; }
-dontwarn com.tencent.**

# TUICallKit/atomicx-core 使用 @Parcelize 注解（编译期生成 CREATOR，运行时不依赖注解类），
# R8 严格模式下会报缺失 kotlinx.parcelize.Parcelize，按 AGP 生成的 missing_rules 抑制该告警。
-dontwarn kotlinx.parcelize.**
