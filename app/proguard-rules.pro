# SiphonGe release 混淆 / 资源收缩规则
#
# app/build.gradle.kts 的 release 构建类型已启用 isMinifyEnabled + isShrinkResources；
# 改动本文件后必须重新构建 release 包并在真机验证（导入订阅 → 连接 → 测速 → 切节点 → 断开）。

# gomobile 生成的 JNI 绑定层（bridge.Bridge / bridge.Protector 及 go.* 运行时）依赖 JNI 按名查找
-keep class go.** { *; }
-keep class bridge.** { *; }

# Go 侧会通过 JNI 反向按名调用 Kotlin 实现的回调接口方法（protect / packageName / ownerUID），
# 实现类被混淆或方法被改名会直接 NoSuchMethodError，必须整体保留。
-keep class * implements bridge.Protector { *; }
-keep class * implements bridge.ProcLookup { *; }

# 不被引用的 native 方法及其所属类不能被裁剪/改名（gomobile 绑定用 JNI 按名查找）
-keepclasseswithmembers class * {
    native <methods>;
}

# 保留 JNI/序列化需要的泛型签名、内部类、异常与注解元数据
-keepattributes Signature,InnerClasses,EnclosingMethod,Exceptions,*Annotation*

# ZXing 扫码解码内部通过反射/泛型按类名创建部分解码器实现
-keep class com.google.zxing.** { *; }