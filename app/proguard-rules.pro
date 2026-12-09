# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class uk.jnna.chat.**$$serializer { *; }
-keepclassmembers class uk.jnna.chat.** { *** Companion; }
-keepclasseswithmembers class uk.jnna.chat.** { kotlinx.serialization.KSerializer serializer(...); }

# Room
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# OkHttp & Okio
-dontwarn okhttp3.**
-dontwarn okio.**

# DataStore
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite { <fields>; }

# JSch (SSH/SFTP)
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**

# Compose
-dontwarn androidx.compose.**

# JNI (llama): native code reads these classes' fields and constructors, and calls the
# callback methods, by name.
-keep class uk.jnna.chat.api.NativeChatCallback { *; }
-keep class * implements uk.jnna.chat.api.NativeChatCallback { *; }
-keep class uk.jnna.chat.api.ChatTemplateToolCall { *; }
-keep class uk.jnna.chat.api.ChatTemplateMessage { *; }
-keep class uk.jnna.chat.api.ChatTemplateTool { *; }
-keep class uk.jnna.chat.api.LlamaChatTemplateRequest { *; }
-keep class uk.jnna.chat.api.ChatTemplateGrammarTrigger { *; }
-keep class uk.jnna.chat.api.LlamaChatTemplateResult { *; }
-keepclasseswithmembernames class uk.jnna.chat.** { native <methods>; }
# Reflection: flavor sandbox factories (AppContainer) and the screenshot fixture (MainActivity).
-keep class uk.jnna.chat.sandbox.FdroidSandboxManagerFactory { <init>(...); }
-keep class uk.jnna.chat.sandbox.PlaySandboxManagerFactory { <init>(...); }
-keep class uk.jnna.chat.screenshot.ScreenshotFixture { *; }# Ktor server: JVM-only debug detection (DevelopmentMode), absent on Android.
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean

# 决定 Z: the embedded sing-box core (app/libs/libbox.aar) reaches these classes from JNI and
# looks methods up by name. The AAR's own consumer rules keep `go.**` and `libbox.**`; what they
# cannot know about is this app's implementation of the core's platform interfaces.
-keep class uk.jnna.chat.tunnel.LibboxTunnelEngine { *; }
-keep class * implements libbox.PlatformInterface { *; }
-keep class * implements libbox.StringIterator { *; }
-keep class * implements libbox.NetworkInterfaceIterator { *; }
-keep class * implements libbox.InterfaceUpdateListener { *; }
