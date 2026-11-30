package com.moltrax.relaytrax

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchitectureBoundaryTest {

    @Test
    fun `data does not depend on security and security does not depend on data`() {
        val dataBuild = File("../core/data/build.gradle.kts").readText()
        val securityBuild = File("../core/security/build.gradle.kts").readText()

        assertFalse(
            ":core:data must receive security through domain ports",
            dataBuild.contains(":core:security"),
        )
        assertFalse(
            ":core:security must not depend on :core:data",
            securityBuild.contains(":core:data"),
        )
        assertTrue(dataBuild.contains("project(\":core:domain\")"))
        assertTrue(securityBuild.contains("project(\":core:domain\")"))
        assertOnlyDomainProjectDependency(dataBuild, ":core:data")
        assertOnlyDomainProjectDependency(securityBuild, ":core:security")
    }

    @Test
    fun `platform and delivery modules depend only on domain`() {
        assertOnlyDomainProjectDependency(File("../core/platform/build.gradle.kts").readText(), ":core:platform")
        assertOnlyDomainProjectDependency(File("../core/delivery/build.gradle.kts").readText(), ":core:delivery")
    }

    @Test
    fun `platform adapters hold no policy queue or transport dependency`() {
        val forbidden = listOf("DeliveryCoordinator", "NotificationTransport", "SmsNoticePolicy", "CallNoticePolicy", "EventRepository")
        val offenders = File("../core/platform/src/main").walkTopDown()
            .filter { it.extension == "kt" }
            .filter { file -> forbidden.any { file.readText().contains(it) } }
            .map { it.name }
            .toList()
        assertTrue("platform code must not reach policy, queue or transport: $offenders", offenders.isEmpty())
    }

    @Test
    fun `telegram and ui modules depend only on domain`() {
        assertOnlyDomainProjectDependency(File("../core/telegram/build.gradle.kts").readText(), ":core:telegram")
        assertOnlyDomainProjectDependency(File("../core/ui/build.gradle.kts").readText(), ":core:ui")
    }

    @Test
    fun `only the telegram and update modules open network connections and only two network permissions exist`() {
        val offenders = listOf("../core", "src/main")
            .flatMap { root -> File(root).walkTopDown().filter { it.extension == "kt" }.toList() }
            .filter { it.invariantSeparatorsPath.contains("/src/main/") }
            .filterNot { it.invariantSeparatorsPath.contains("/build/") }
            .filterNot { it.invariantSeparatorsPath.contains("/core/telegram/") }
            .filterNot { it.invariantSeparatorsPath.contains("/core/update/") }
            .filter { file ->
                val text = file.readText()
                text.contains("HttpURLConnection") || text.contains("okhttp") || text.contains("java.net.Socket")
            }
        assertTrue("network access outside :core:telegram: $offenders", offenders.isEmpty())

        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android.permission.INTERNET"))
        assertTrue(manifest.contains("android.permission.ACCESS_NETWORK_STATE"))
        assertFalse(manifest.contains("android:usesCleartextTraffic=\"true\""))
    }

    @Test
    fun `the update module stays narrow and installing needs only the user-confirmed permission`() {
        assertOnlyDomainProjectDependency(File("../core/update/build.gradle.kts").readText(), ":core:update")

        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android.permission.REQUEST_INSTALL_PACKAGES"))
        assertFalse(manifest.contains("android.permission.INSTALL_PACKAGES"))
        assertFalse(manifest.contains("android.permission.DELETE_PACKAGES"))
        assertFalse(manifest.contains("android.permission.MANAGE_EXTERNAL_STORAGE"))

        val provider = File("src/main/res/xml/update_file_paths.xml").readText()
        assertTrue(provider.contains("<files-path name=\"updates\" path=\"updates/\" />"))
        assertFalse(provider.contains("root-path") || provider.contains("external"))
        assertFalse(provider.contains("path=\".\"") || provider.contains("path=\"/\""))
    }

    private fun assertOnlyDomainProjectDependency(build: String, module: String) {
        val projects = Regex("project\\(\"(:[a-z:]+)\"\\)")
            .findAll(build)
            .map { it.groupValues[1] }
            .toSet()
        assertTrue(
            "$module may only depend on :core:domain, found $projects",
            projects == setOf(":core:domain"),
        )
    }

    @Test
    fun `manifest disables backup and declares both rule files`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()

        assertTrue(manifest.contains("android:allowBackup=\"false\""))
        assertTrue(manifest.contains("android:fullBackupContent=\"@xml/backup_rules\""))
        assertTrue(manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))
        assertTrue(manifest.contains("android:name=\".RelayTraxApplication\""))
    }

    @Test
    fun `backup rules exclude every app private domain`() {
        val legacy = File("src/main/res/xml/backup_rules.xml").readText()
        val extraction = File("src/main/res/xml/data_extraction_rules.xml").readText()

        for (domain in listOf("database", "file", "sharedpref", "external")) {
            assertTrue(
                "legacy backup rules must exclude $domain",
                legacy.contains("domain=\"$domain\""),
            )
            assertTrue(
                "data extraction rules must exclude $domain",
                extraction.contains("domain=\"$domain\""),
            )
        }
        assertTrue(extraction.contains("<cloud-backup>"))
        assertTrue(extraction.contains("<device-transfer>"))
    }

    @Test
    fun `no destructive Room fallback is configured`() {
        val factory = File("../core/data/src/main/kotlin/com/moltrax/relaytrax/data/db/DatabaseFactory.kt")
            .readText()

        assertFalse(factory.contains("fallbackToDestructiveMigration"))
        assertTrue(factory.contains("addMigrations(*MIGRATIONS)"))
    }
}
