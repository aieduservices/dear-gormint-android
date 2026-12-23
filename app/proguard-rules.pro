# No reflection-based serialization is used; default rules are sufficient.

# Credential Manager finds its Play Services provider by reflection (Google sign-in in the Feed tab).
-if class androidx.credentials.CredentialManager
-keep class androidx.credentials.playservices.** {
  *;
}

