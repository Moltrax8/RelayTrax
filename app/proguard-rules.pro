# Release shrinking (R8). Room, WorkManager and Compose ship their own consumer rules.
# Keep readable stack traces for crash reports from the device.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
# Components the system creates by name are kept through the manifest. Receivers reach the app through
# PlatformEntryPoints, which is plain Kotlin.
-dontwarn org.slf4j.**
