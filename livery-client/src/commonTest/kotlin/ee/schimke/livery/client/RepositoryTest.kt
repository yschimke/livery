package ee.schimke.livery.client

import de.infix.testBalloon.framework.core.testSuite
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import ee.schimke.livery.protocol.Manifest
import ee.schimke.livery.protocol.NamedValue
import ee.schimke.livery.protocol.PlacementRule
import ee.schimke.livery.protocol.ThemePack
import ee.schimke.livery.protocol.ManifestSignature
import ee.schimke.livery.protocol.TemplateRef
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.serialization.json.Json

val RepositoryTest by testSuite {
  testFixture {
    object {
      val json = Json { encodeDefaults = false }

      val key = "pk".encodeUtf8()

      /** A fake host: the manifest, its signature and every blob in [Fx.manifest]. */
      inner class Host(var manifest: Manifest, var signed: Boolean = true) : Fetcher {
        val requests = mutableListOf<String>()
        var down = false
        var blobsDown = false
        var blobRequested: CompletableDeferred<Unit>? = null
        var resumeBlobs: CompletableDeferred<Unit>? = null
        var pauseSha: String? = null
        override suspend fun get(url: String, etag: String?): FetchResult {
          requests += url
          if (down) return FetchResult.Failed(503, "down")
          if (blobsDown && !url.endsWith(".json")) return FetchResult.Failed(503, "blobs down")
          val bytes = json.encodeToString(Manifest.serializer(), manifest).encodeUtf8()
          return when {
            url.endsWith("manifest.json") -> if (etag == "e${manifest.serial}") FetchResult.NotModified else FetchResult.Ok(bytes, "e${manifest.serial}")
            url.endsWith("manifest.sig.json") -> if (!signed) FetchResult.Failed(404, "none") else
              FetchResult.Ok(json.encodeToString(ManifestSignature.serializer(), ManifestSignature(keyId = "k", signature = okio.Buffer().write(key).write(bytes.size.toString().encodeUtf8()).readByteString().base64())).encodeUtf8(), null)
            else -> {
              val sha = url.substringAfterLast('/').removeSuffix(".rc")
              if (pauseSha == null || pauseSha == sha) {
                blobRequested?.complete(Unit)
                resumeBlobs?.await()
              }
              val names = listOf("default-v7", "default-v8", "default-v9", "default-launcher", "default-wear-small", "retro-v7", "retro-launcher")
              names.map(Fx::blob).firstOrNull { FakeCrypto.sha(it) == sha }?.let { FetchResult.Ok(it, null) } ?: FetchResult.Failed(404, "no blob")
            }
          }
        }
      }

      var now = 1_000L

      val blobs = MemoryBlobStore()

      val kv = MemoryKeyValueStore()

      fun repo(host: Host, bundled: TemplateRepository.Bundled? = null) = TemplateRepository(
        StaticSource("https://cdn.example/catalog/main"), host, FakeCrypto,
        TrustPolicy.Signed(listOf(TrustedKey("k", key))), blobs, kv, { now }, listOf(Fx.inApp, Fx.launcher), bundled,
      )

      val q = TemplateQuery("live/status-tile@1", Fx.inApp)

      fun replacement(): Manifest {
        return Fx.manifest(serial = 2).let { m -> m.copy(templates = m.templates.map { entry ->
          val bytes = Fx.blob(if (entry.target.surface == "launcher-widget") "retro-launcher" else "retro-v7")
          if (entry.designId == "tile-default") entry.copy(sha256 = FakeCrypto.sha(bytes), bytes = bytes.size.toLong()) else entry
        }) }
      }

      suspend fun kotlinx.coroutines.CoroutineScope.checkPendingRevocation(design: Boolean) {
        val original = Fx.manifest()
        val host = Host(original)
        val store = MemoryBlobStore()
        val values = MemoryKeyValueStore()
        val bundled = TemplateRepository.Bundled(original) { sha ->
          listOf("default-v7", "default-v8", "default-launcher").map(Fx::blob).firstOrNull { FakeCrypto.sha(it) == sha }
        }
        fun open() = TemplateRepository(StaticSource("https://cdn.example/catalog/main"), host, FakeCrypto,
          TrustPolicy.Signed(listOf(TrustedKey("k", key))), store, values, { now }, listOf(Fx.inApp), bundled)
        val r = open()
        r.refresh()
        val old = assertNotNull(r.resolve(q))
        host.manifest = original.copy(serial = 2,
          designs = original.designs.map {
            when (it.id) {
              "tile-default" -> it.copy(revoked = design)
              else -> it.copy(install = ee.schimke.livery.protocol.InstallPolicy.Always)
            }
          },
          templates = original.templates.map {
            if (it.designId == "tile-default") it.copy(revoked = !design)
            else it.copy(sha256 = FakeCrypto.sha(Fx.blob("missing")))
          })
        host.blobRequested = CompletableDeferred()
        host.resumeBlobs = CompletableDeferred()
        val refreshing = async { r.refresh(force = true) }
        host.blobRequested!!.await()
        suspend fun withdrawn(repository: TemplateRepository) {
          assertNull(repository.resolve(q), "withdrawn content must not return through bundled fallback")
          assertNull(repository.ensure(TemplateRef(sha256 = old.entry.sha256), q))
          assertNull(repository.bundledTemplate(old.entry.sha256, q))
          if (design) assertFalse(repository.automaticallySelectable("tile-default"))
        }
        withdrawn(r)
        withdrawn(open())
        host.resumeBlobs!!.complete(Unit)
        assertIs<RefreshResult.Failed>(refreshing.await())
        withdrawn(open())
        now = original.expiresAtEpochMs + TemplateRepository.STALE_GRACE_MS + 1
        withdrawn(open())
      }
    }
  } asContextForEach {
    test("refresh downloads always designs for every target") {
      val host = Host(Fx.manifest())
      val r = repo(host)
      assertEquals(RefreshResult.Updated(1), r.refresh())
      // in-app v7/v8 (v9 too new) + launcher for the Always design; nothing of the OnRequest one.
      assertEquals(3, blobs.keys().size)
      assertEquals(LoadedTemplate.Origin.Fresh, r.resolve(q)?.origin)
      assertEquals(RefreshResult.Skipped("fresh"), r.refresh())
    }

    test("unsigned and rolled back manifests are refused") {
      val host = Host(Fx.manifest(serial = 5))
      val r = repo(host)
      r.refresh()
      host.manifest = Fx.manifest(serial = 4)
      assertIs<RefreshResult.Failed>(r.refresh(force = true)).also { assertTrue("rollback" in it.reason) }
      host.manifest = Fx.manifest(serial = 6); host.signed = false
      assertIs<RefreshResult.Failed>(r.refresh(force = true))
      assertEquals(5, r.manifest()?.serial)
    }

    test("revalidates with etag") {
      val host = Host(Fx.manifest())
      val r = repo(host)
      r.refresh(); now += 120_000
      assertEquals(RefreshResult.Unchanged, r.refresh())
    }

    test("failing host backs off and keeps serving cache") {
      val host = Host(Fx.manifest())
      val r = repo(host)
      r.refresh(); host.down = true; now += 120_000
      assertIs<RefreshResult.Failed>(r.refresh())
      assertEquals(RefreshResult.Skipped("backing off"), r.refresh())
      assertNotNull(r.resolve(q))
    }

    test("refresh keeps the playable snapshot until replacement downloads finish") { execution -> execution.testScope.run {
      val host = Host(Fx.manifest())
      val r = repo(host)
      r.refresh()
      val original = assertNotNull(r.resolve(q))
      host.manifest = replacement()
      host.blobRequested = CompletableDeferred()
      host.resumeBlobs = CompletableDeferred()
      host.pauseSha = FakeCrypto.sha(Fx.blob("retro-launcher"))
      val refreshing = async { r.refresh(force = true) }
      host.blobRequested!!.await()
      assertEquals(1, r.current()?.serial)
      assertEquals(original.entry.sha256, r.resolve(q)?.entry?.sha256)
      assertEquals(1, repo(host).current()?.serial, "a concurrently opened repository sees the playable disk snapshot")
      val downloaded = FakeCrypto.sha(Fx.blob("retro-v7"))
      assertNotNull(blobs.get(downloaded))
      r.prune()
      assertNotNull(blobs.get(downloaded), "pruning must retain the replacement while its other downloads are pending")
      host.resumeBlobs!!.complete(Unit)
      assertEquals(RefreshResult.Updated(2), refreshing.await())
      assertEquals(2, r.current()?.serial)
      assertEquals(FakeCrypto.sha(Fx.blob("retro-v7")), r.resolve(q)?.entry?.sha256)
    } }

    test("failed replacement keeps cache but still records the accepted serial") {
      val host = Host(Fx.manifest())
      val r = repo(host)
      r.refresh()
      host.manifest = replacement(); host.blobsDown = true
      assertIs<RefreshResult.Failed>(r.refresh(force = true))
      assertEquals(1, r.current()?.serial)
      assertNotNull(r.resolve(q))
      val rollback = repo(Host(Fx.manifest()))
      assertIs<RefreshResult.Failed>(rollback.refresh(force = true)).also { assertTrue("rollback" in it.reason) }
      host.blobsDown = false
      assertEquals(RefreshResult.Updated(2), r.refresh(force = true))
      assertEquals(2, r.current()?.serial)
    }

    test("pending replacement retries after backoff even while the old catalog is fresh") {
      val host = Host(Fx.manifest().copy(ttlSeconds = 3600))
      val r = repo(host)
      r.refresh()
      host.manifest = replacement(); host.blobsDown = true
      assertIs<RefreshResult.Failed>(r.refresh(force = true))
      assertEquals(RefreshResult.Skipped("backing off"), r.refresh())
      now += 60_001
      host.blobsDown = false
      assertEquals(RefreshResult.Updated(2), r.refresh(), "pending serial bypasses the old cache's TTL")
      assertEquals(2, r.current()?.serial)
    }

    test("refresh notifies readers when another repository activated a newer snapshot") {
      val host = Host(Fx.manifest())
      val first = repo(host)
      first.refresh()
      val second = repo(host)
      assertEquals(1, second.manifest()?.serial)
      val before = second.revision.value
      host.manifest = replacement()
      first.refresh(force = true)
      assertEquals(RefreshResult.Skipped("fresh"), second.refresh())
      assertEquals(before + 1, second.revision.value)
      assertEquals(2, second.manifest()?.serial)
    }

    test("refresh withdrawals use the latest persisted playable snapshot") {
      val host = Host(Fx.manifest())
      val first = repo(host)
      first.refresh()
      val second = repo(host)
      assertEquals(1, second.manifest()?.serial)
      host.manifest = replacement()
      assertEquals(RefreshResult.Updated(2), first.refresh(force = true))
      val latest = assertNotNull(first.resolve(q))
      host.manifest = replacement().copy(serial = 3,
        designs = replacement().designs.map { it.copy(revoked = it.id != "tile-default") },
        templates = replacement().templates.map {
          if (it.target.surface == "launcher-widget") it.copy(sha256 = FakeCrypto.sha(Fx.blob("missing"))) else it
        })
      assertIs<RefreshResult.Failed>(second.refresh(force = true))
      assertEquals(2, second.manifest()?.serial, "withdrawals must retain the newest activated snapshot")
      val reopened = repo(host)
      assertEquals(2, reopened.manifest()?.serial)
      assertEquals(latest.entry.sha256, reopened.resolve(q)?.entry?.sha256)
      assertTrue(reopened.manifest()!!.designs.filter { it.id != "tile-default" }.all { it.revoked })
    }

    test("withdrawals for content absent from the active catalog still apply to the bundle") { execution -> execution.testScope.run {
      for (design in listOf(false, true)) {
        val original = Fx.manifest()
        val active = if (design) original.copy(serial = 2,
          designs = original.designs.filter { it.id != "tile-default" }.map { it.copy(install = ee.schimke.livery.protocol.InstallPolicy.Always) },
          templates = original.templates.filter { it.designId != "tile-default" }) else replacement()
        val host = Host(active)
        val store = MemoryBlobStore()
        val values = MemoryKeyValueStore()
        val bundled = TemplateRepository.Bundled(original) { sha ->
          listOf("default-v7", "default-v8", "default-launcher").map(Fx::blob).firstOrNull { FakeCrypto.sha(it) == sha }
        }
        fun open() = TemplateRepository(StaticSource("https://cdn.example/catalog/main"), host, FakeCrypto,
          TrustPolicy.Signed(listOf(TrustedKey("k", key))), store, values, { now }, listOf(Fx.inApp), bundled)
        val r = open()
        assertEquals(RefreshResult.Updated(2), r.refresh())
        val oldHash = FakeCrypto.sha(Fx.blob("default-v7"))
        assertNotNull(r.bundledTemplate(oldHash, q))
        host.manifest = active.copy(serial = 3,
          designs = active.designs + if (design) listOf(original.design("tile-default")!!.copy(revoked = true)) else emptyList(),
          templates = active.templates.map { it.copy(sha256 = FakeCrypto.sha(Fx.blob("missing"))) } +
            if (!design) original.templates.filter { it.designId == "tile-default" }.map { it.copy(revoked = true) } else emptyList())
        host.blobRequested = CompletableDeferred()
        host.resumeBlobs = CompletableDeferred()
        val before = r.revision.value
        val refreshing = async { r.refresh(force = true) }
        host.blobRequested!!.await()
        assertEquals(before + 1, r.revision.value, "bundle-only withdrawal must replan slots before downloads finish")
        assertNull(r.bundledTemplate(oldHash, q))
        host.resumeBlobs!!.complete(Unit)
        assertIs<RefreshResult.Failed>(refreshing.await())
        assertNull(r.bundledTemplate(oldHash, q))
        assertNull(open().bundledTemplate(oldHash, q), "bundle-only withdrawals survive restart")
        if (design) {
          now = original.expiresAtEpochMs + TemplateRepository.STALE_GRACE_MS + 1
          assertFalse(open().automaticallySelectable("tile-default"))
          now = 1_000
        }
      }
    } }

    test("design revocation applies before replacement downloads finish") { execution -> execution.testScope.checkPendingRevocation(true) }

    test("template revocation applies before replacement downloads finish") { execution -> execution.testScope.checkPendingRevocation(false) }

    test("install is explicit and preview does not install") {
      val r = repo(Host(Fx.manifest()))
      r.refresh()
      val retro = r.designs("live/status-tile@1").single { it.design.id == "tile-retro" }
      assertFalse(retro.installed); assertTrue(retro.downloadBytes > 0)
      // Chosen but not installed: draws the default, never nothing.
      assertEquals("tile-default", r.resolve(q.copy(designId = "tile-retro"))?.entry?.designId)
      assertEquals("tile-retro", r.preview("tile-retro", q)?.entry?.designId)
      assertFalse("tile-retro" in r.installedIds())
      assertTrue(r.install("tile-retro"))
      assertTrue(r.designs("live/status-tile@1").single { it.design.id == "tile-retro" }.installed)
      r.uninstall("tile-retro"); r.prune()
      assertNull(blobs.get(Fx.manifest().templates[5].sha256))
    }

    test("revision moves when what resolve can answer changes") {
      val host = Host(Fx.manifest())
      val r = repo(host)
      assertEquals(0, r.revision.value)
      r.refresh()
      assertEquals(1, r.revision.value, "a newly accepted catalog")
      r.refresh(force = true)
      assertEquals(1, r.revision.value, "not modified: nothing new to answer")
      assertTrue(r.install("tile-retro"))
      assertEquals(2, r.revision.value)
      r.uninstall("tile-retro")
      assertEquals(3, r.revision.value)
    }

    test("cache only ensure downloads nothing and records the miss") {
      val host = Host(Fx.manifest())
      val r = repo(host)
      r.refresh()
      val retro = Fx.manifest().templates.first { it.designId == "tile-retro" && it.target == Fx.inAppV7 }
      val ref = TemplateRef(sha256 = retro.sha256)
      val before = host.requests.size
      val cacheOnly = CacheOnly()
      assertNull(kotlinx.coroutines.withContext(cacheOnly) { r.ensure(ref, q) }, "not on the device: unavailable now")
      assertEquals(before, host.requests.size, "and nothing was fetched")
      assertEquals(1, cacheOnly.misses)
      assertTrue(cacheOnly.fetchMissed(), "fetched off the render path")
      assertNotNull(kotlinx.coroutines.withContext(CacheOnly()) { r.ensure(ref, q) }, "the next render plays it")
    }

    test("revision moves when a retry downloads what an earlier refresh missed") {
      val host = Host(Fx.manifest())
      val r = repo(host)
      host.blobsDown = true
      r.refresh()
      assertEquals(1, r.revision.value, "catalog accepted, templates missing")
      host.blobsDown = false
      r.refresh() // fresh: only the downloads retry
      assertEquals(2, r.revision.value, "the missing templates arrived")
      r.refresh()
      assertEquals(2, r.revision.value, "nothing new")
    }

    test("falls back to bundled when nothing is cached") {
      val bundledManifest = Fx.manifest()
      val r = repo(Host(Fx.manifest()).apply { down = true }, TemplateRepository.Bundled(bundledManifest) { sha ->
        listOf("default-v8").map(Fx::blob).firstOrNull { FakeCrypto.sha(it) == sha }
      })
      r.refresh()
      assertEquals(LoadedTemplate.Origin.Bundled, r.resolve(q)?.origin)
    }

    /**
     * A bundled catalog's manifest is decoded when a template is first resolved, not when the repository is built:
     * an app builds it on the main thread at start, and resolves on whichever thread prepares the first screen.
     */
    test("the bundled manifest is decoded when first used and once") {
      var decoded = 0
      val r = repo(Host(Fx.manifest()).apply { down = true }, TemplateRepository.Bundled({ decoded++; Fx.manifest() }) { sha ->
        listOf("default-v8").map(Fx::blob).firstOrNull { FakeCrypto.sha(it) == sha }
      })
      assertEquals(0, decoded, "built, nothing decoded")
      assertEquals(LoadedTemplate.Origin.Bundled, r.resolve(q)?.origin)
      r.resolve(q)
      assertEquals(1, decoded, "decoded once, on first use")
    }

    test("resolving a template again reads nothing and gives the same template") {
      var reads = 0
      val r = repo(Host(Fx.manifest()).apply { down = true }, TemplateRepository.Bundled(Fx.manifest()) { sha ->
        reads++
        listOf("default-v8").map(Fx::blob).firstOrNull { FakeCrypto.sha(it) == sha }
      })
      r.refresh()
      val first = assertNotNull(r.resolve(q))
      val second = assertNotNull(r.resolve(q))
      assertEquals(1, reads, "the bundled blob is read once, not per plan")
      assertSame(first.bytes, second.bytes, "one copy of a template's bytes")
      assertEquals(first, second)
    }

    test("a template loaded twice is the same template whichever array holds its bytes") {
      val entry = Fx.entry("tile-default", "default-v8", Fx.inAppV8)
      val a = LoadedTemplate(entry, null, Fx.blob("default-v8"), LoadedTemplate.Origin.Bundled, Fx.tile)
      val b = LoadedTemplate(entry, null, Fx.blob("default-v8"), LoadedTemplate.Origin.Bundled, Fx.tile)
      assertEquals(a, b)
      assertEquals(a.hashCode(), b.hashCode())
      assertNotEquals(a, a.copy(origin = LoadedTemplate.Origin.Fresh))
      assertNotEquals(a, LoadedTemplate(Fx.entry("tile-retro", "retro-v8", Fx.inAppV8), null, Fx.blob("retro-v8"), LoadedTemplate.Origin.Bundled, Fx.tile))
    }

    test("placements and themes come from the bundled catalog before any download") {
      val pack = ThemePack("dusk", "Dusk", "dark", mapOf("theme.primary" to NamedValue.Color(0xFF102030)))
      val rule = PlacementRule("spring", "home.top", TemplateRef(designId = "default"), priority = 1)
      val bundledManifest = Fx.manifest().copy(themes = listOf(pack), placements = listOf(rule))
      val r = repo(Host(Fx.manifest()).apply { down = true }, TemplateRepository.Bundled(bundledManifest) { null })
      r.refresh()
      assertEquals(null, r.manifest(), "nothing downloaded")
      assertEquals(bundledManifest, r.current())
      assertEquals(NamedValue.Color(0xFF102030), r.theme("dusk")?.values?.get("theme.primary"))
      assertEquals(null, r.theme("dawn"))
      val decision = LocalRulesDecider({ r.current() }, MemoryFrequencyStore())
        .decide("home.top", DecisionContext(now, "android", "en", 1, "install"))
      assertEquals("local:spring", decision?.decisionId)
    }

    test("release memory drops in memory caches and reloads from store without changing revision") {
      val backingKv = MemoryKeyValueStore()
      var manifestReads = 0
      val countingKv = object : KeyValueStore by backingKv {
        override suspend fun get(key: String): String? {
          if (key.endsWith("/manifest")) manifestReads++
          return backingKv.get(key)
        }
      }
      val backingBlobs = MemoryBlobStore()
      var blobReads = 0
      val countingBlobs = object : BlobStore by backingBlobs {
        override suspend fun get(sha256: String): ByteString? {
          blobReads++
          return backingBlobs.get(sha256)
        }
      }
      val host = Host(Fx.manifest())
      val r = TemplateRepository(
        StaticSource("https://cdn.example/catalog/main"), host, FakeCrypto,
        TrustPolicy.Signed(listOf(TrustedKey("k", key))), countingBlobs, countingKv, { now }, listOf(Fx.inApp, Fx.launcher),
      )

      // Safe to call before anything is cached.
      r.releaseMemory()
      assertEquals(0, r.revision.value)
      assertNull(r.manifest())

      assertEquals(RefreshResult.Updated(1), r.refresh())
      val revisionAfterRefresh = r.revision.value
      val readsAfterRefresh = manifestReads

      // Cached in memory: manifest() and current() do not hit kv.
      val cachedManifest = assertNotNull(r.manifest())
      assertEquals(cachedManifest, r.current())
      assertEquals(readsAfterRefresh, manifestReads)

      val firstTemplate = assertNotNull(r.resolve(q))
      val blobReadsAfterFirstResolve = blobReads
      assertEquals(firstTemplate, r.resolve(q))
      assertEquals(blobReadsAfterFirstResolve, blobReads, "memoized document bytes serve repeat resolves")

      // releaseMemory() drops both caches without modifying kv or revision.
      r.releaseMemory()
      assertEquals(revisionAfterRefresh, r.revision.value)

      // Next manifest() reloads from kv, then caches again.
      assertEquals(cachedManifest, r.manifest())
      assertEquals(readsAfterRefresh + 1, manifestReads)
      assertEquals(cachedManifest, r.manifest())
      assertEquals(readsAfterRefresh + 1, manifestReads)

      // Next current() after releaseMemory() also reloads from kv without changing revision.
      r.releaseMemory()
      assertEquals(cachedManifest, r.current())
      assertEquals(readsAfterRefresh + 2, manifestReads)
      assertEquals(revisionAfterRefresh, r.revision.value)

      // Next resolve() reloads document bytes from the blob store.
      assertEquals(firstTemplate, r.resolve(q))
      assertTrue(blobReads > blobReadsAfterFirstResolve, "document memo was cleared and reloaded from blobs")
      assertEquals(revisionAfterRefresh, r.revision.value)
    }
  }
}
