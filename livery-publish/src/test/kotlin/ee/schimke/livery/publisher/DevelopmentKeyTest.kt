package ee.schimke.livery.publisher

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import okio.ByteString.Companion.encodeUtf8
import ee.schimke.livery.client.DevelopmentKey
import ee.schimke.livery.client.JavaCrypto
import ee.schimke.livery.client.ManifestVerifier
import ee.schimke.livery.client.TrustPolicy
import ee.schimke.livery.client.Verification
import ee.schimke.livery.protocol.Manifest
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.serialization.json.Json

/** The published development key's two halves belong together, in the client and the CLI. */
val DevelopmentKeyTest by testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
  test("a manifest signed with the development key verifies against it") {
    val sig = Signing.sign(manifest, DevelopmentSigningKey.PRIVATE_KEY, DevelopmentSigningKey.KEY_ID)
    assertEquals(DevelopmentKey.KEY_ID, sig.keyId)
    val accepted = assertIs<Verification.Accepted>(
      ManifestVerifier(JavaCrypto, TrustPolicy.Signed(listOf(DevelopmentKey.trusted))).verify(manifest, sig, ::parse),
    )
    assertEquals(DevelopmentKey.trusted, accepted.key)
  }

  test("an app that trusts only its own key refuses it") {
    val sig = Signing.sign(manifest, DevelopmentSigningKey.PRIVATE_KEY, DevelopmentSigningKey.KEY_ID)
    val own = Signing.generate()
    val ownKey = ee.schimke.livery.client.TrustedKey("app", java.util.Base64.getDecoder().decode(own.publicRawBase64).let { okio.ByteString.of(*it) })
    assertEquals(
      Verification.Rejected("untrusted key ${DevelopmentKey.KEY_ID}"),
      ManifestVerifier(JavaCrypto, TrustPolicy.Signed(listOf(ownKey))).verify(manifest, sig, ::parse),
    )
  }
}

private val manifest = """{"catalog":"dev","serial":1,"generatedAtEpochMs":0,"expiresAtEpochMs":1}""".encodeUtf8()

private fun parse(bytes: okio.ByteString) = Json { ignoreUnknownKeys = true }.decodeFromString(Manifest.serializer(), bytes.utf8())
