# No reflection-based serialization is used; default rules are sufficient.

# The Feed page calls DGApp.watch(...) by name through the WebView JavaScript bridge.
-keepclassmembers class * {
  @android.webkit.JavascriptInterface <methods>;
}

# Credential Manager finds its Play Services provider by reflection (Google sign-in in the Feed tab).
-if class androidx.credentials.CredentialManager
-keep class androidx.credentials.playservices.** {
  *;
}

