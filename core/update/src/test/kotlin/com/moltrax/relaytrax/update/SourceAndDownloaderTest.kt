package com.moltrax.relaytrax.update

import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ReleaseCandidate
import com.moltrax.relaytrax.domain.ReleaseManifest
import com.moltrax.relaytrax.domain.testing.FixedClock
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Scripted GitHub: bytes by URL, optional failures, and a record of every request. */
internal class FakeUpdateHttp : UpdateHttp {
    class Reply(val status: Int, val body: ByteArray = ByteArray(0), val error: IOException? = null)

    val replies = mutableMapOf<String, Reply>()
    val requests = mutableListOf<Pair<String, String?>>()
    var streamChunks: List<ByteArray> = emptyList()
    var streamStatus = 200
    var streamError: IOException? = null
    var onFirstChunk: suspend () -> Unit = {}

    override suspend fun getBytes(url: String, accept: String?, maxBytes: Long): UpdateHttpResponse {
        requests += url to accept
        val reply = replies[url] ?: return UpdateHttpResponse(404, ByteArray(0))
        reply.error?.let { throw it }
        if (reply.body.size > maxBytes) throw TooLargeException()
        return UpdateHttpResponse(reply.status, reply.body)
    }

    override suspend fun stream(url: String, maxBytes: Long, sink: (ByteArray, Int) -> Unit): Int {
        requests += url to null
        var total = 0L
        for ((index, chunk) in streamChunks.withIndex()) {
            total += chunk.size
            if (total > maxBytes) throw TooLargeException()
            sink(chunk, chunk.size)
            if (index == 0) onFirstChunk()
        }
        streamError?.let { throw it }
        return streamStatus
    }
}

class GitHubReleaseSourceTest {

    private val owner = "Moltrax8"
    private val repo = "RelayTrax"
    private val clock = FixedClock(Instant.parse("2026-11-30T00:00:00Z"))
    private val http = FakeUpdateHttp()
    private val source = GitHubReleaseSource(http, clock)
    private val listUrl = "https://api.github.com/repos/$owner/$repo/releases?per_page=20"
    private fun download(name: String) = "https://github.com/$owner/$repo/releases/download/v1/$name"

    private fun asset(name: String, url: String = download(name), size: Long? = null) =
        """{"name":"$name","browser_download_url":"$url"${size?.let { ""","size":$it""" } ?: ""}}"""

    private fun release(
        draft: Boolean = false,
        prerelease: Boolean = false,
        tag: String = "v1",
        assets: List<String> = listOf(asset("relaytrax-release.json"), asset("relaytrax-1.0.0.apk")),
    ) = """{"tag_name":"$tag","draft":$draft,"prerelease":$prerelease,"assets":[${assets.joinToString(",")}]}"""

    private fun serve(vararg releases: String, manifest: String = manifestJson()) {
        http.replies[listUrl] = FakeUpdateHttp.Reply(200, "[${releases.joinToString(",")}]".toByteArray())
        http.replies[download("relaytrax-release.json")] = FakeUpdateHttp.Reply(200, manifest.toByteArray())
    }

    private suspend fun fetch(force: Boolean = true) = source.fetchStable(force)
    private fun failure(outcome: Outcome<*>) = (outcome as Outcome.Failure).failure

    // P09-01
    @Test
    fun noReleasesOrOnlyDraftsAndPrereleasesMeansNothingToOffer() = runTest {
        serve()
        assertNull((fetch() as Outcome.Success).value)
        serve(release(draft = true), release(prerelease = true))
        assertNull((fetch() as Outcome.Success).value)
    }

    @Test
    fun theNewestStableReleaseBecomesACandidateWithTheAssetAddress() = runTest {
        serve(release())
        val candidate = (fetch() as Outcome.Success).value!!
        assertEquals(10_000, candidate.versionCode)
        assertEquals("com.moltrax.relaytrax", candidate.packageName)
        assertEquals(29, candidate.minSdk)
        assertEquals(download("relaytrax-1.0.0.apk"), candidate.downloadUrl)
    }

    @Test
    fun aNewerPrereleaseAndADraftAreSkippedForTheNewestStable() = runTest {
        serve(release(prerelease = true, tag = "v9"), release(draft = true, tag = "v8"), release(tag = "v1"))
        assertEquals(download("relaytrax-1.0.0.apk"), (fetch() as Outcome.Success).value!!.downloadUrl)
    }

    @Test
    fun theTagTextIsNeverUsedToDecideWhichVersionThisIs() = runTest {
        serve(release(tag = "v999.0.0-nonsense"), manifest = manifestJson(versionCode = "5"))
        assertEquals(5, (fetch() as Outcome.Success).value!!.versionCode)
    }

    @Test
    fun theRequestIsTheFixedRepositoryWithNoCredentials() = runTest {
        serve(release())
        fetch()
        assertEquals(listUrl to "application/vnd.github+json", http.requests.first())
        assertEquals(download("relaytrax-release.json"), http.requests[1].first)
    }

    @Test
    fun aPrivateRepositoryAndServerProblemsAreReportedNotCrashed() = runTest {
        for (status in listOf(403, 404)) {
            http.replies[listUrl] = FakeUpdateHttp.Reply(status)
            val outcome = fetch()
            assertEquals(FailureKind.NOT_FOUND, failure(outcome).kind)
            assertEquals("Updates are unavailable", failure(outcome).safeMessage)
        }
        http.replies[listUrl] = FakeUpdateHttp.Reply(503)
        assertEquals(FailureKind.TRANSIENT_NETWORK, failure(fetch()).kind)
        http.replies[listUrl] = FakeUpdateHttp.Reply(200, "<html>".toByteArray())
        assertEquals(FailureKind.VERIFICATION, failure(fetch()).kind)
        http.replies[listUrl] = FakeUpdateHttp.Reply(0, error = IOException("down"))
        assertEquals(FailureKind.TRANSIENT_NETWORK, failure(fetch()).kind)
    }

    // P09-02
    @Test
    fun malformedOversizedOrMissingManifestsAreRejected() = runTest {
        serve(release(), manifest = "{}")
        assertEquals(FailureKind.VERIFICATION, failure(fetch()).kind)

        serve(release(), manifest = manifestJson(extra = ""","url":"https://evil.example/a.apk""""))
        assertEquals(FailureKind.VERIFICATION, failure(fetch()).kind)

        serve(release(), manifest = manifestJson(changelog = "\"" + "x".repeat(70_000) + "\""))
        assertEquals(FailureKind.VERIFICATION, failure(fetch()).kind)

        serve(release())
        http.replies[download("relaytrax-release.json")] = FakeUpdateHttp.Reply(404)
        assertEquals(FailureKind.VERIFICATION, failure(fetch()).kind)
    }

    @Test
    fun anAmbiguousOrMissingAssetIsRejected() = runTest {
        serve(release(assets = listOf(asset("relaytrax-1.0.0.apk"))))
        assertEquals(FailureKind.VERIFICATION, failure(fetch()).kind)

        serve(release(assets = listOf(asset("relaytrax-release.json"), asset("relaytrax-release.json"), asset("relaytrax-1.0.0.apk"))))
        assertEquals(FailureKind.VERIFICATION, failure(fetch()).kind)

        serve(release(assets = listOf(asset("relaytrax-release.json"))))
        assertEquals(FailureKind.VERIFICATION, failure(fetch()).kind)

        serve(release(assets = listOf(asset("relaytrax-release.json"), asset("relaytrax-1.0.0.apk"), asset("relaytrax-1.0.0.apk"))))
        assertEquals(FailureKind.VERIFICATION, failure(fetch()).kind)
    }

    @Test
    fun anAssetFromAnotherRepositoryOrHostIsRejected() = runTest {
        val wrongRepo = "https://github.com/someone/else/releases/download/v1/relaytrax-1.0.0.apk"
        val wrongHost = "https://evil.example/Moltrax8/RelayTrax/releases/download/v1/relaytrax-1.0.0.apk"
        val http1 = "http://github.com/$owner/$repo/releases/download/v1/relaytrax-1.0.0.apk"
        for (url in listOf(wrongRepo, wrongHost, http1)) {
            serve(release(assets = listOf(asset("relaytrax-release.json"), asset("relaytrax-1.0.0.apk", url))))
            assertEquals(url, FailureKind.VERIFICATION, failure(fetch()).kind)
        }
        serve(release(assets = listOf(asset("relaytrax-release.json", wrongRepo.replace("relaytrax-1.0.0.apk", "relaytrax-release.json")), asset("relaytrax-1.0.0.apk"))))
        assertEquals(FailureKind.VERIFICATION, failure(fetch()).kind)
    }

    @Test
    fun theDownloadAddressNeverComesFromTheManifest() = runTest {
        serve(release(), manifest = manifestJson(assetName = "\"relaytrax-1.0.0.apk\""))
        val candidate = (fetch() as Outcome.Success).value!!
        assertTrue(candidate.downloadUrl.startsWith("https://github.com/$owner/$repo/releases/download/"))
    }

    @Test
    fun anAssetSizeThatDisagreesWithTheManifestIsRejected() = runTest {
        serve(release(assets = listOf(asset("relaytrax-release.json"), asset("relaytrax-1.0.0.apk", size = 999))))
        assertEquals(FailureKind.VERIFICATION, failure(fetch()).kind)
        serve(release(assets = listOf(asset("relaytrax-release.json"), asset("relaytrax-1.0.0.apk", size = 1024))))
        assertTrue(fetch() is Outcome.Success)
    }

    @Test
    fun aRedirectOutsideGitHubOrAnOversizedReplyIsAVerificationFailure() = runTest {
        http.replies[listUrl] = FakeUpdateHttp.Reply(0, error = RedirectNotAllowedException())
        assertEquals(FailureKind.VERIFICATION, failure(fetch()).kind)
        http.replies[listUrl] = FakeUpdateHttp.Reply(0, error = TooLargeException())
        assertEquals(FailureKind.VERIFICATION, failure(fetch()).kind)
    }

    @Test
    fun theLookupIsCachedForFifteenMinutesAndForcingBypassesIt() = runTest {
        serve(release())
        fetch(force = false)
        val first = http.requests.size
        fetch(force = false)
        assertEquals(first, http.requests.size)

        clock.instant = clock.instant.plus(Duration.ofMinutes(5))
        fetch(force = false)
        assertEquals(first, http.requests.size)

        fetch(force = true)
        assertTrue(http.requests.size > first)
        val afterForce = http.requests.size

        clock.instant = clock.instant.plus(Duration.ofMinutes(20))
        fetch(force = false)
        assertTrue(http.requests.size > afterForce)
    }

    @Test
    fun aFailedLookupIsNotCached() = runTest {
        http.replies[listUrl] = FakeUpdateHttp.Reply(503)
        assertTrue(fetch(force = false) is Outcome.Failure)
        serve(release())
        assertTrue((fetch(force = false) as Outcome.Success).value != null)
    }
}

class ApkDownloaderTest {

    private val directory: File = Files.createTempDirectory("relay-update").toFile().also { it.deleteOnExit() }
    private val http = FakeUpdateHttp()
    private var freeSpace = Long.MAX_VALUE
    private val downloader = ApkDownloader(http, directory) { freeSpace }

    private val payload = ByteArray(5_000) { (it % 251).toByte() }
    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    private fun candidate(
        bytes: ByteArray = payload,
        size: Long = bytes.size.toLong(),
        hash: String = sha(bytes),
    ) = ReleaseCandidate(
        ReleaseManifest(
            1, "com.moltrax.relaytrax", 10_001, "1.0.1", 29, "relaytrax-1.0.1.apk", size, hash,
            Instant.parse("2026-11-29T12:00:00Z"), "Notes",
        ),
        "https://github.com/Moltrax8/RelayTrax/releases/download/v1/relaytrax-1.0.1.apk",
    )

    private fun files() = directory.listFiles()?.map { it.name }.orEmpty().sorted()

    // P09-03
    @Test
    fun aMatchingDownloadIsStoredOnlyAfterTheChecksumAndSizeMatch() = runTest {
        http.streamChunks = payload.toList().chunked(1_000).map { it.toByteArray() }
        val progress = mutableListOf<Long>()
        val result = downloader.download(candidate()) { done, total ->
            progress += done
            assertEquals(5_000L, total)
        }

        val apk = (result as Outcome.Success).value
        assertEquals(sha(payload), apk.sha256)
        assertEquals(5_000L, apk.sizeBytes)
        assertEquals(listOf("relaytrax-10001.apk"), files())
        assertTrue(File(apk.path).readBytes().contentEquals(payload))
        assertEquals(listOf(1_000L, 2_000L, 3_000L, 4_000L, 5_000L), progress)
    }

    @Test
    fun aCorruptedDownloadIsRejectedAndNothingIsLeftBehind() = runTest {
        val corrupted = payload.copyOf().also { it[10] = (it[10] + 1).toByte() }
        http.streamChunks = listOf(corrupted)
        val failure = (downloader.download(candidate()) as Outcome.Failure).failure
        assertEquals(FailureKind.VERIFICATION, failure.kind)
        assertTrue(files().isEmpty())
    }

    @Test
    fun aDownloadThatIsTooShortOrTooLongIsRejected() = runTest {
        http.streamChunks = listOf(payload.copyOf(4_999))
        assertEquals(FailureKind.VERIFICATION, (downloader.download(candidate()) as Outcome.Failure).failure.kind)
        assertTrue(files().isEmpty())

        http.streamChunks = listOf(payload, ByteArray(10))
        assertEquals(FailureKind.VERIFICATION, (downloader.download(candidate()) as Outcome.Failure).failure.kind)
        assertTrue(files().isEmpty())
    }

    @Test
    fun anInterruptedDownloadIsTransientAndLeavesNoPartialFile() = runTest {
        http.streamChunks = listOf(payload.copyOf(2_000))
        http.streamError = IOException("reset")
        val failure = (downloader.download(candidate()) as Outcome.Failure).failure
        assertEquals(FailureKind.TRANSIENT_NETWORK, failure.kind)
        assertTrue(files().isEmpty())
    }

    @Test
    fun anErrorStatusOrAForbiddenRedirectLeavesNothingBehind() = runTest {
        http.streamChunks = listOf(payload)
        http.streamStatus = 404
        assertEquals(FailureKind.TRANSIENT_NETWORK, (downloader.download(candidate()) as Outcome.Failure).failure.kind)
        assertTrue(files().isEmpty())

        http.streamStatus = 200
        http.streamError = RedirectNotAllowedException()
        assertEquals(FailureKind.VERIFICATION, (downloader.download(candidate()) as Outcome.Failure).failure.kind)
        assertTrue(files().isEmpty())
    }

    @Test
    fun cancellingMidDownloadRemovesThePartialFile() = runBlocking {
        val started = CompletableDeferred<Unit>()
        http.streamChunks = listOf(payload.copyOf(1_000), payload.copyOf(1_000))
        http.onFirstChunk = {
            started.complete(Unit)
            awaitCancellation()
        }
        val job = launch { downloader.download(candidate()) }
        started.await()
        assertTrue(files().isNotEmpty())
        job.cancelAndJoin()
        assertTrue(files().isEmpty())
    }

    @Test
    fun notEnoughFreeSpaceStopsBeforeAnyRequestOrFile() = runTest {
        freeSpace = 5_000L + 50L * 1024 * 1024 - 1
        val failure = (downloader.download(candidate()) as Outcome.Failure).failure
        assertEquals(FailureKind.STORAGE, failure.kind)
        assertTrue(http.requests.isEmpty())
        assertTrue(files().isEmpty())

        freeSpace = 5_000L + 50L * 1024 * 1024
        http.streamChunks = listOf(payload)
        assertTrue(downloader.download(candidate()) is Outcome.Success)
    }

    @Test
    fun aLeftoverPartialFileIsReplacedAndCleanupRemovesEverything() = runTest {
        File(directory, "relaytrax-10001.apk.part").writeBytes(ByteArray(10))
        http.streamChunks = listOf(payload)
        assertTrue(downloader.download(candidate()) is Outcome.Success)
        assertEquals(listOf("relaytrax-10001.apk"), files())

        downloader.cleanup()
        assertTrue(files().isEmpty())
        assertFalse(directory.listFiles()?.any { it.name.endsWith(".part") } ?: false)
    }
}
