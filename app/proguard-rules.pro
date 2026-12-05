# ============================================================
# 陈律工具箱 · Release R8 混淆/收缩规则
# 说明：release 已开启 isMinifyEnabled=true + isShrinkResources=true，
# 开启前请用现有的 JVM 回归测试 + 手工冒烟验证（docx/PDF/pptx/公众号）。
# ============================================================

# ---------- kotlinx.serialization ----------
# 生成的 serializer 类与 Companion 查找需保留，否则运行时抛 MissingFieldException。
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

# 保留各 @Serializable 类生成的 $serializer。
-keep,includedescriptorclasses class com.wb.**$$serializer { *; }
-keepclassmembers class com.wb.** {
    *** Companion;
}
-keepclasseswithmembers class com.wb.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# ---------- PDFBox (tom-roush pdfbox-android) ----------
# PDFBox 依赖反射与资源查找定位字体/加密处理器，整体保留以保证加页码/盖章正确。
-keep,allowoptimization class org.apache.pdfbox.** { *; }
-keepclassmembers class org.apache.pdfbox.** { *; }

# ---------- jsoup ----------
# jsoup 通过反射读写 HTML 属性与数据，保留核心运行类。
-keep class org.jsoup.** { *; }

# ---------- commonmark ----------
# commonmark 解析器按类型分发，保留其访问扩展点所需成员。
-dontwarn org.commonmark.**

# ---------- 可选 / 被排除的可选依赖 ----------
# JP2（JPEG2000）解码器：pdfbox-android 的可选模块，本项目未引入；R8 报 Missing class。
-dontwarn com.gemalto.jp2.**

# BouncyCastle：app/build.gradle.kts 已 exclude，PDFBox 加密（PublicKeySecurityHandler）
# 未使用。缺类仅发生在该未被调用的加密路径上，忽略即可。
-dontwarn org.bouncycastle.**

# jspecify 空值注解（jsoup 依赖）：仅为编译期元数据，运行时无需类。
-dontwarn org.jspecify.annotations.**

# ---------- JGit（Git 备份）----------
# 【关键】JGit 内部大量使用反射实例化类，最典型的是 org.eclipse.jgit.internal.JGitText：
# 它的 get() 通过 JGit NLS 机制的 Class.getDeclaredConstructor() 反射构造自身。
# R8 混淆会把类名改成短名（如 s7.a）并移除无参构造，导致推送时抛
# java.lang.Error: NoSuchMethodException: s7.a.<init>[] 崩溃（main 线程直接杀死 App）。
# 因此必须整体保留 JGit 的类名与成员（含无参构造），否则 clone/pull/push 任一路径都可能崩。
-keep class org.eclipse.jgit.** { *; }
-keepclassmembers class org.eclipse.jgit.** { public <init>(); }

# JGit 是桌面/server 端库，部分可选路径引用了 Android 不存在的 JDK 类：
# - java.lang.management / javax.management：GC 锁与 JMX 监控，本 App 不调用；
# - org.ietf.jgss：SPNEGO  Negotiate 认证，本 App 只用 HTTPS 用户名+令牌 Basic 认证。
# 这些类仅在未被调用的分支上被引用，忽略缺失警告即可，不影响 clone/commit/push。
-dontwarn java.lang.management.**
-dontwarn javax.management.**
-dontwarn org.ietf.jgss.**
# slf4j-api 的绑定器：Android 无实现，LoggerFactory 会降级到 NOP logger，不影响 git 操作。
-dontwarn org.slf4j.impl.**