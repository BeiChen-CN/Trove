-dontwarn org.slf4j.helpers.SubstituteLogger
-dontwarn okhttp3.internal.platform.**
-dontwarn io.ktor.network.sockets.SocketBase**
-dontwarn kotlinx.datetime.**
# Desktop 不使用库中的 Android 设备辅助类或 GraalVM 原生映像支持。
-dontwarn com.aurora.gplayapi.android.**
-dontwarn okhttp3.internal.graal.**

# gplayapi 的 AAR consumer rule：保留 protobuf lite 反射读取的字段。
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite {
    <fields>;
}
