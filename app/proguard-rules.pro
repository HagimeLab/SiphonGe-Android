# SiphonGe release 混淆 / 资源收缩规则
#
# app/build.gradle.kts 的 release 构建类型已启用 isMinifyEnabled + isShrinkResources；
# 改动本文件后必须重新构建 release 包并在真机验证（导入订阅 → 连接 → 测速 → 切节点 → 断开）。

# gomobile 生成的 JNI 绑定层（bridge.Bridge / bridge.Protector 及 go.* 运行时）依赖 JNI 按名查找
-keep class go.** { *; }
-keep class bridge.** { *; }

# 不被引用的 native 方法名/签名不能被裁剪（gomobile 绑定用反射 + JNI）
-keepclasseswithmembernames class * {
    native <methods>;
}

# ZXing 扫码解码内部通过反射/泛型按类名创建部分解码器实现
-keep class com.google.zxing.** { *; }