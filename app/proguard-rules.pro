# Keep native methods
-keepclassmembers class * {
    native <methods>;
}

# Keep classes that are used as a parameter type of methods that are also marked as keep
# to preserve changing those methods' signature.
-keep class helium314.keyboard.latin.dictionary.Dictionary
-keep class helium314.keyboard.latin.NgramContext
-keep class helium314.keyboard.latin.makedict.ProbabilityInfo

# after upgrading to gradle 8, stack traces contain "unknown source"
-keepattributes SourceFile,LineNumberTable
-dontobfuscate

# the native code of sherpa-onnx finds classes, fields and methods by name, and the library comes without rules
-keep class com.k2fsa.sherpa.onnx.** { *; }

# the native code finds its methods by the class name
-keep class helium314.keyboard.latin.dictation.cleanup.OnnxTagger { *; }
