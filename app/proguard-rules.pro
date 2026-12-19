# SiphonGe release 混淆 / 资源收缩规则（预留）
#
# 注意：当前 app/build.gradle.kts 的 release 构建类型尚未启用 isMinifyEnabled，
# 启用前必须用真机验证 release 包（导入订阅 → 连接 → 测速 → 切节点 → 断开）。

# gomobile 生成的 JNI 绑定层（bridge.Bridge / bridge.Protector 及 go.* 运行时）依赖 JNI 按名查找
-keep class go.** { *; }
-keep class bridge.** { *; }

# 不被引用的 native 方法名/签名不能被裁剪（gomobile 绑定用反射 + JNI）
-keepclasseswithmembernames class * {
    native <methods>;
}