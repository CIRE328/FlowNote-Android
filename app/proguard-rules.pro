# FlowNote ProGuard / R8 规则
# 说明：依赖库（Compose、Room、kotlinx.serialization、ML Kit、AppCompat）大多自带 consumer 规则，
# 这里只补充本项目与少数仍在运行时依赖反射/类名的第三方库所需规则。

# 保留行号与源文件名，便于混淆后的崩溃堆栈还原定位
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# 保留注解与泛型签名：kotlinx.serialization / Room / Tink 的泛型与注解解析依赖它们
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# ---- 本项目：清单声明的组件与入口 ----
-keep class com.flownote.learning.FlowNoteApp { *; }
-keep class com.flownote.learning.MainActivity { *; }
-keep class com.flownote.learning.widget.ReviewWidgetProvider { *; }
-keep class com.flownote.learning.model.FlowNoteHceService { *; }
-keep class com.flownote.learning.model.VoiceCaptureService { *; }
-keep class com.flownote.learning.model.NotificationService { *; }
-keep class com.flownote.learning.model.ReviewReminderScheduler { *; }

# 领域模型与存储实体：字段名直接出现在 Room 列映射、DataStore JSON 键与接力包线格式中
-keepclassmembers class com.flownote.learning.model.** {
    <fields>;
}
-keepclassmembers class com.flownote.learning.data.** {
    <fields>;
}

# ---- Room ----
# Room 生成的 Database_Impl / Dao_Impl 由 room-runtime 的 consumer 规则保留，这里兜底
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-dontwarn androidx.room.paging.**

# ---- kotlinx.serialization ----
# 本项目以 JsonElement 树 API 为主，@Serializable 仅少量使用，保留序列化器与伴生对象
-keepattributes RuntimeVisibleAnnotations
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}
-keepclassmembers class <2>$<3> {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class ** {
    @kotlinx.serialization.Serializable <methods>;
}

# ---- Tink（敏感凭据：云端 Key 加密存储，运行时按类名注册原语）----
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.crypto.tink.**

# ---- PDFBox Android（文档解析）----
# 不再整包保留：AAR 自带 consumer 规则，已覆盖唯一需要反射的安全处理器：
#   -keep,allowobfuscation class * extends ...SecurityHandler { public <init>(...); }
#   -keep,allowobfuscation class ...documentinterchange.** { *; }
# 其余类由 R8 按可达性裁剪；若构建报缺失类再按需补点规则。
-dontwarn com.tom_roush.**
-dontwarn javax.annotation.**
-dontwarn org.bouncycastle.**

# ---- ML Kit 端侧 OCR ----
# 不再整包保留：AAR 自带 consumer 规则（保留 native 方法名），其余类由 R8 按可达性裁剪。
# 运行期由 MlKitOcrSmokeTest 在设备上验证；若构建报缺失类，再按需补点规则。
-dontwarn com.google.mlkit.**

# ---- 协程 / DataStore / Compose ----
-dontwarn kotlinx.coroutines.**
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}

# 保留 Parcelable CREATOR（系统跨进程传递 / Intent 反序列化使用）
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}

# 保留枚举 valueOf/values（断言性依赖，避免 R8 优化后反射失败）
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
