# 保留 Vosk 与 JNA 原生反射调用类
-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.Structure { *; }
-keep class * implements com.sun.jna.Callback { *; }

# 保留 TensorFlow Lite 解释器原生类
-keep class org.tensorflow.lite.** { *; }

# 保留 Pinyin4j 映射资源加载类
-keep class net.sourceforge.pinyin4j.** { *; }
-keep class com.hp.hpl.sparta.** { *; }
