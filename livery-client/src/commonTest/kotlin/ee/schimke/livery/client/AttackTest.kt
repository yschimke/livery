package ee.schimke.livery.client

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.livery.protocol.Arm
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.Design
import ee.schimke.livery.protocol.Experiment
import ee.schimke.livery.protocol.ImageProxy
import ee.schimke.livery.protocol.InstallPolicy
import ee.schimke.livery.protocol.Manifest
import ee.schimke.livery.protocol.ManifestSignature
import ee.schimke.livery.protocol.NamedValue
import ee.schimke.livery.protocol.PlacementRule
import ee.schimke.livery.protocol.Projection
import ee.schimke.livery.protocol.TemplateRef
import ee.schimke.livery.protocol.ThemePack
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8

/**
 * A catalog host that is wrong, by accident or on purpose: every attack leaves the client on the
 * catalog it had (or the bundled one), and a fixed catalog afterwards is taken up again.
 */
val AttackTest by testSuite {
  testFixture {
    object {
      val json = Json { encodeDefaults = false }

      val key = "pk".encodeUtf8()

      val otherKey = "other".encodeUtf8()

      fun sign(bytes: ByteString, with: ByteString = key, keyId: String = "k") =
        json.encodeToString(
          ManifestSignature.serializer(),
          ManifestSignature(keyId = keyId, signature = Buffer().write(with).write(bytes.size.toString().encodeUtf8()).readByteString().base64()),
        ).encodeUtf8()

      /** Serves [manifestBytes] (or [manifest] encoded), its signature, and blobs from [blobs]. */
      inner class Host(var manifest: Manifest) : Fetcher {
        var manifestBytes: ByteString? = null
        var signature: ((ByteString) -> ByteString?) = { sign(it) }
        /** What a blob URL serves, by its name: the real blob unless swapped. */
        var blobOverride: ((sha: String, real: ByteString?) -> ByteString?) = { _, real -> real }
        val names = listOf("default-v7", "default-v8", "default-v9", "default-launcher", "default-wear-small", "retro-v7", "retro-launcher")

        fun bytes() = manifestBytes ?: json.encodeToString(Manifest.serializer(), manifest).encodeUtf8()

        override suspend fun get(url: String, etag: String?): FetchResult = when {
          url.endsWith("manifest.json") -> FetchResult.Ok(bytes(), null)
          url.endsWith("manifest.sig.json") -> signature(bytes())?.let { FetchResult.Ok(it, null) } ?: FetchResult.Failed(404, "none")
          else -> {
            val sha = url.substringAfterLast('/').removeSuffix(".rc")
            val real = names.map(Fx::blob).firstOrNull { FakeCrypto.sha(it) == sha }
            blobOverride(sha, real)?.let { FetchResult.Ok(it, null) } ?: FetchResult.Failed(404, "no blob")
          }
        }
      }

      var now = 1_000L

      val blobs = MemoryBlobStore()

      val kv = MemoryKeyValueStore()

      val q = TemplateQuery("live/status-tile@1", Fx.inApp)

      fun repo(host: Host, keys: List<TrustedKey> = listOf(TrustedKey("k", key))) = TemplateRepository(
        StaticSource("https://cdn.example/catalog/main"), host, FakeCrypto,
        TrustPolicy.Signed(keys), blobs, kv, { now }, listOf(Fx.inApp, Fx.launcher),
      )

      /** A good catalog at serial 5, accepted and resolvable: what every attack must leave in place. */
      suspend fun accepted(): Pair<Host, TemplateRepository> {
        val host = Host(Fx.manifest(serial = 5))
        val r = repo(host)
        assertEquals(RefreshResult.Updated(5), r.refresh())
        assertNotNull(r.resolve(q))
        return host to r
      }

      /** After a refused refresh: the old catalog still plays, and the next good one is taken up. */
      suspend fun stillServesAndRecovers(host: Host, r: TemplateRepository, result: RefreshResult) {
        assertIs<RefreshResult.Failed>(result, "refused")
        assertEquals(5, r.manifest()?.serial)
        assertNotNull(r.resolve(q), "the previous catalog still plays")
        host.manifestBytes = null
        host.signature = { sign(it) }
        host.blobOverride = { _, real -> real }
        now += 10 * 60 * 60 * 1000L // past any backoff
        host.manifest = Fx.manifest(serial = 6, expires = now + 10_000_000)
        assertEquals(RefreshResult.Updated(6), r.refresh(force = true), "a fixed catalog is taken up")
        assertNotNull(r.resolve(q))
      }
    }
  } asContextForEach {
    test("malformed json is refused") {
      val (host, r) = accepted()
      host.manifestBytes = "{\"catalog\": \"test\", \"serial\": 9, \"templates\": [".encodeUtf8()
      stillServesAndRecovers(host, r, r.refresh(force = true))
    }

    test("wrong types in a well formed manifest are refused") {
      val (host, r) = accepted()
      host.manifestBytes = "{\"catalog\": \"test\", \"serial\": \"nine\", \"generatedAtEpochMs\": 0, \"expiresAtEpochMs\": 1}".encodeUtf8()
      stillServesAndRecovers(host, r, r.refresh(force = true))
    }

    test("a manifest for a newer client is refused") {
      val (host, r) = accepted()
      host.manifest = Fx.manifest(serial = 9).copy(minClient = 999)
      stillServesAndRecovers(host, r, r.refresh(force = true))
    }

    test("a rolled back serial is refused") {
      val (host, r) = accepted()
      host.manifest = Fx.manifest(serial = 4)
      stillServesAndRecovers(host, r, r.refresh(force = true))
    }

    test("a missing signature is refused") {
      val (host, r) = accepted()
      host.manifest = Fx.manifest(serial = 9)
      host.signature = { null }
      stillServesAndRecovers(host, r, r.refresh(force = true))
    }

    test("a signature by an untrusted key is refused") {
      val (host, r) = accepted()
      host.manifest = Fx.manifest(serial = 9)
      host.signature = { sign(it, otherKey, keyId = "attacker") }
      stillServesAndRecovers(host, r, r.refresh(force = true))
    }

    test("a signature under a trusted key id but another key is refused") {
      val (host, r) = accepted()
      host.manifest = Fx.manifest(serial = 9)
      host.signature = { sign(it, otherKey) }
      stillServesAndRecovers(host, r, r.refresh(force = true))
    }

    test("a signature over other bytes is refused") {
      val (host, r) = accepted()
      // Signed for the honest manifest, then swapped for another one of a different length.
      val honest = json.encodeToString(Manifest.serializer(), Fx.manifest(serial = 9)).encodeUtf8()
      host.manifest = Fx.manifest(serial = 9).copy(provenance = mapOf("x" to "an attacker's edit"))
      host.signature = { sign(honest) }
      stillServesAndRecovers(host, r, r.refresh(force = true))
    }

    test("garbage signature json is refused") {
      val (host, r) = accepted()
      host.manifest = Fx.manifest(serial = 9)
      host.signature = { "not json at all".encodeUtf8() }
      stillServesAndRecovers(host, r, r.refresh(force = true))
    }

    test("a key limited to a prefix cannot sign other contracts") {
      val host = Host(Fx.manifest(serial = 5))
      val r = repo(host, keys = listOf(TrustedKey("k", key, contractPrefixes = setOf("ads/"))))
      assertIs<RefreshResult.Failed>(r.refresh()).also { assertTrue("may not sign" in it.reason, it.reason) }
      assertNull(r.resolve(q))
    }

    test("a blob whose bytes do not match its hash is never stored or played") {
      val host = Host(Fx.manifest(serial = 5))
      host.blobOverride = { _, real -> real?.let { "rc:evil-but-same-length".encodeUtf8().substring(0, it.size) } }
      val r = repo(host)
      r.refresh()
      assertTrue(blobs.keys().isEmpty(), "nothing stored: ${blobs.keys()}")
      assertNull(r.resolve(q), "nothing to play: the app draws its native fallback")
      host.blobOverride = { _, real -> real }
      now += 10 * 60 * 60 * 1000L
      host.manifest = Fx.manifest(serial = 5, expires = now + 10_000_000)
      r.refresh(force = true)
      assertNotNull(r.resolve(q), "the honest blobs, served again, are taken up")
    }

    test("a blob longer than the manifest says is refused") {
      val host = Host(Fx.manifest(serial = 5))
      host.blobOverride = { _, real -> real?.let { Buffer().write(it).writeUtf8("trailing").readByteString() } }
      val r = repo(host)
      r.refresh()
      assertNull(r.resolve(q))
    }

    test("a replacement with bad blobs keeps the previous catalog") {
      val (host, r) = accepted()
      val before = assertNotNull(r.resolve(q))
      // A new catalog whose default design points at bytes the host serves wrongly.
      val bad = "rc:replacement".encodeUtf8()
      host.manifest = Fx.manifest(serial = 6).let { m ->
        m.copy(templates = m.templates.map { if (it.designId == "tile-default") it.copy(sha256 = FakeCrypto.sha(bad), bytes = bad.size.toLong()) else it })
      }
      host.blobOverride = { sha, real -> if (sha == FakeCrypto.sha(bad)) "rc:not-the-replacement".encodeUtf8() else real }
      assertIs<RefreshResult.Failed>(r.refresh(force = true))
      assertEquals(before.entry.sha256, r.resolve(q)?.entry?.sha256, "the previous catalog still plays")
    }

    test("an expired catalog stops playing after its grace period") {
      val host = Host(Fx.manifest(serial = 5, expires = 2_000))
      val r = repo(host)
      r.refresh()
      assertEquals(LoadedTemplate.Origin.Fresh, r.resolve(q)?.origin)
      now = 3_000
      assertEquals(LoadedTemplate.Origin.Stale, r.resolve(q)?.origin, "stale, and reported so")
      now = 2_000 + 31L * 24 * 60 * 60 * 1000
      assertNull(r.resolve(q), "past the grace period nothing of it plays")
    }

    test("a template over the players budget is never downloaded or picked") {
      val small = Fx.inApp.copy(maxBytes = 5)
      val host = Host(Fx.manifest(serial = 5))
      val r = TemplateRepository(
        StaticSource("https://cdn.example/catalog/main"), host, FakeCrypto,
        TrustPolicy.Signed(listOf(TrustedKey("k", key))), blobs, kv, { now }, listOf(small),
      )
      r.refresh()
      assertNull(r.resolve(TemplateQuery("live/status-tile@1", small)))
    }

    test("a template for another contract is never picked for this one") {
      // The design is the tile's, the template claims another contract: neither query gets it.
      val host = Host(Fx.manifest(serial = 5).let { m -> m.copy(templates = m.templates.map { it.copy(contract = "ads/banner@1") }) })
      val r = repo(host)
      r.refresh()
      assertNull(r.resolve(q))
      assertNull(r.resolve(TemplateQuery("ads/banner@1", Fx.inApp)))
    }

    test("a template needing a feature the player has not allowed is never picked") {
      val host = Host(Fx.manifest(serial = 5).let { m -> m.copy(templates = m.templates.map { it.copy(features = listOf("particles")) }) })
      val r = repo(host)
      r.refresh()
      assertNull(r.resolve(q))
    }

    /**
     * The catalog says which features a template uses (the publisher reads them from the document),
     * and the client believes it: a signed manifest that leaves `features` out gets a particle
     * document played by a player that never allowed particles. Only the signature stands between a
     * player and a document's real operations.
     */
    test("undeclared features are taken on trust") {
      val (_, r) = accepted()
      assertTrue(assertNotNull(r.resolve(q)).entry.features.isEmpty())
    }

    test("a hostile manifest url for blobs still only stores bytes with the signed hash") {
      // blobBase points at another host: integrity rests on the signed hashes, and holds.
      val host = Host(Fx.manifest(serial = 5).copy(blobBase = "https://evil.example/"))
      host.blobOverride = { _, real -> real?.let { "rc:evil".encodeUtf8() } }
      val r = repo(host)
      r.refresh()
      assertTrue(blobs.keys().isEmpty())
      assertNull(r.resolve(q))
    }

    test("a huge manifest is read whole") {
      // There is no size limit on the manifest or its blobs: the repository asks its Fetcher without
      // one (TemplateRepository.refresh, fetchVerified), so a hostile host can serve as much as it
      // likes before the signature is checked. Here 50k entries of junk still parse and are refused
      // only for their signature.
      val (host, r) = accepted()
      val junk = Fx.manifest(serial = 9).let { m -> m.copy(templates = List(50_000) { i -> m.templates[0].copy(designId = "d$i") }) }
      host.manifest = junk
      host.signature = { null }
      stillServesAndRecovers(host, r, r.refresh(force = true))
    }

    testSuite("a scoped key") {
      val adsBase = Manifest(
        catalog = "ads",
        serial = 5,
        generatedAtEpochMs = 0,
        expiresAtEpochMs = 10_000_000,
        contracts = listOf(Contract(id = "ads/banner", major = 1)),
        designs = listOf(Design("ad-1", "ads/banner@1", "Ad", install = InstallPolicy.Always)),
      )
      val scope = setOf("ads/")

      test("signs an in-scope manifest with no global sections") {
        assertEquals(RefreshResult.Updated(5), repo(Host(adsBase), keys = listOf(TrustedKey("k", key, contractPrefixes = scope))).refresh())
      }

      val cases = listOf(
        "imageProxy" to adsBase.copy(imageProxy = ImageProxy("https://img.example/{url}")),
        "themes" to adsBase.copy(themes = listOf(ThemePack("dusk", "Dusk", "dark", mapOf("theme.primary" to NamedValue.Color(0xFF000000))))),
        "placements" to adsBase.copy(placements = listOf(PlacementRule("p", "home.top", TemplateRef(designId = "ad-1")))),
        "asks" to adsBase.copy(asks = listOf(ee.schimke.livery.protocol.AskRule("a", "home.top"))),
        "experiments" to adsBase.copy(experiments = listOf(Experiment("e", listOf(Arm("control"))))),
        "projections" to adsBase.copy(projections = listOf(Projection("p", "kind", "ads/banner@1"))),
        "contracts" to adsBase.copy(contracts = listOf(Contract(id = "live/status-tile", major = 1))),
      )
      for ((name, badManifest) in cases) test("cannot sign $name of its own or out of its scope") {
        val r = TemplateRepository(
          StaticSource("https://cdn.example/ads/$name"), Host(badManifest), FakeCrypto,
          TrustPolicy.Signed(listOf(TrustedKey("k", key, contractPrefixes = scope))), MemoryBlobStore(), MemoryKeyValueStore(), { now }, listOf(Fx.inApp),
        )
        val res = assertIs<RefreshResult.Failed>(r.refresh(), name)
        assertTrue("may not sign" in res.reason, "$name: ${res.reason}")
      }
    }

    test("a scoped key cannot revoke another contracts design by id collision") {
      val bundledManifest = Fx.manifest(serial = 5)
      val bundled = TemplateRepository.Bundled(bundledManifest) { sha ->
        listOf("default-v7", "default-v8", "default-launcher").map(Fx::blob).firstOrNull { FakeCrypto.sha(it) == sha }
      }
      // Same design id ("tile-default") as bundled, but under a different contract ("ads/banner@1").
      val adsRevocation = Manifest(
        catalog = "test",
        serial = 6,
        generatedAtEpochMs = 0,
        expiresAtEpochMs = 10_000_000,
        designs = listOf(Design("tile-default", "ads/banner@1", "Ad", revoked = true, install = InstallPolicy.Always)),
        templates = listOf(Fx.entry("tile-default", "default-v8", Fx.inAppV8, revoked = true).copy(contract = "ads/banner@1")),
      )
      val host = Host(adsRevocation)
      val r = TemplateRepository(
        StaticSource("https://cdn.example/catalog/main"), host, FakeCrypto,
        TrustPolicy.Signed(listOf(TrustedKey("k", key, contractPrefixes = setOf("ads/")))),
        MemoryBlobStore(), MemoryKeyValueStore(), { now }, listOf(Fx.inApp), bundled,
      )
      assertEquals(RefreshResult.Updated(6), r.refresh())
      // The bundled live/status-tile@1 design named "tile-default" must NOT be revoked by ads/banner@1.
      assertNotNull(r.resolve(q), "another contract's design with the same id must stay playable")
      assertNotNull(r.bundledTemplate(FakeCrypto.sha(Fx.blob("default-v8")), q))
    }

    test("a manifest from another catalog or channel is refused") {
      val (host, r) = accepted()
      host.manifest = Fx.manifest(serial = 6).copy(catalog = "other-catalog")
      val badCatalog = r.refresh(force = true)
      assertIs<RefreshResult.Failed>(badCatalog).also { assertTrue("catalog/channel" in it.reason, it.reason) }
      stillServesAndRecovers(host, r, badCatalog)

      host.manifest = Fx.manifest(serial = 7, expires = now + 10_000_000).copy(channel = "staging")
      val badChannel = r.refresh(force = true)
      assertIs<RefreshResult.Failed>(badChannel).also { assertTrue("catalog/channel" in it.reason, it.reason) }
      assertEquals(6, r.manifest()?.serial)
    }

    test("a fresh install refuses catalog or channel mismatch against bundled") {
      val bundled = TemplateRepository.Bundled(Fx.manifest(serial = 5)) { sha ->
        listOf("default-v8").map(Fx::blob).firstOrNull { FakeCrypto.sha(it) == sha }
      }
      val host = Host(Fx.manifest(serial = 6).copy(catalog = "other"))
      val r = TemplateRepository(
        StaticSource("https://cdn.example/catalog/main"), host, FakeCrypto,
        TrustPolicy.Signed(listOf(TrustedKey("k", key))), MemoryBlobStore(), MemoryKeyValueStore(),
        { now }, listOf(Fx.inApp), bundled,
      )
      assertIs<RefreshResult.Failed>(r.refresh()).also { assertTrue("catalog/channel" in it.reason, it.reason) }
      assertNull(r.manifest())
      assertEquals(LoadedTemplate.Origin.Bundled, r.resolve(q)?.origin)
    }

    test("a fresh install refuses downgrade below bundled serial") {
      val bundled = TemplateRepository.Bundled(Fx.manifest(serial = 10)) { sha ->
        listOf("default-v8").map(Fx::blob).firstOrNull { FakeCrypto.sha(it) == sha }
      }
      val host = Host(Fx.manifest(serial = 9))
      val r = TemplateRepository(
        StaticSource("https://cdn.example/catalog/main"), host, FakeCrypto,
        TrustPolicy.Signed(listOf(TrustedKey("k", key))), MemoryBlobStore(), MemoryKeyValueStore(),
        { now }, listOf(Fx.inApp), bundled,
      )
      assertIs<RefreshResult.Failed>(r.refresh()).also { assertTrue("rollback" in it.reason, it.reason) }
      assertNull(r.manifest())
      assertEquals(LoadedTemplate.Origin.Bundled, r.resolve(q)?.origin)

      // Equal or higher serial is accepted.
      host.manifest = Fx.manifest(serial = 10)
      assertEquals(RefreshResult.Updated(10), r.refresh(force = true))
    }

    test("an already expired manifest is refused on refresh while stale cache still plays") {
      val (host, r) = accepted()
      // Advance past the cached manifest's expiry (within grace period): stale cache still plays.
      now = 10_000_001L
      assertEquals(LoadedTemplate.Origin.Stale, r.resolve(q)?.origin)
      // A freshly fetched manifest that is already expired at `now` is refused.
      host.manifest = Fx.manifest(serial = 6, expires = 10_000_001L)
      assertIs<RefreshResult.Failed>(r.refresh(force = true)).also { assertTrue("expired" in it.reason, it.reason) }
      assertEquals(5, r.manifest()?.serial)
      assertEquals(LoadedTemplate.Origin.Stale, r.resolve(q)?.origin, "stale cache continues serving during grace period")
      // A non-expired manifest recovers.
      host.manifest = Fx.manifest(serial = 6, expires = now + 10_000_000L)
      assertEquals(RefreshResult.Updated(6), r.refresh(force = true))
      assertEquals(LoadedTemplate.Origin.Fresh, r.resolve(q)?.origin)
    }
  }
}
