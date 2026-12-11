# kotlinx.serialization, Retrofit 3 and OkHttp ship their own consumer keep rules.
# Retrofit service interfaces are accessed through reflection proxies; keep their generic signatures.
-keepattributes Signature, InnerClasses, EnclosingMethod, RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations
-keep,allowobfuscation,allowshrinking interface cz.vymak.lampyris.data.api.FireflyApi
