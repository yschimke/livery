package ee.schimke.livery.a2ui.compose

import androidx.a2ui.model.protocol.A2uiClientErrorMessage
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.a2ui.A2uiSurface
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rcplayer.protocol.RcBitmapData
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcShaderData
import ee.schimke.composeai.rcplayer.protocol.RcTextData
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.livery.client.JavaCrypto
import ee.schimke.livery.client.TemplateSignatures
import ee.schimke.livery.client.TrustedKey
import ee.schimke.livery.instantiate.AgentBytesPolicy
import ee.schimke.livery.instantiate.DocumentAdmission
import ee.schimke.livery.instantiate.RiskyFeature
import ee.schimke.livery.protocol.TemplateEvent
import ee.schimke.livery.publisher.build
import java.io.File
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** The document itself in the A2UI message: `template: {inline, signature}` (PROTOCOL.md §3.4–3.5). */
object InlineFixtures {
  private val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
  val key = TrustedKey("app", pair.public.encoded.takeLast(32).toByteArray().toByteString())

  /**
   * The sample's real promo banner document, as its catalog publishes it: the build's template processors run over
   * the tree's `.rc`, so an agent naming a bundled document by its hash names the published bytes, from the manifest.
   */
  val banner: ByteString = File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }).let { tree ->
    val built = ee.schimke.livery.publisher.CatalogBuilder(now = { 0 }).build(tree, ee.schimke.livery.publisher.Layout.Static, serial = 0)
    val entry = built.manifest.templates.single { it.designId == "banner-classic" && it.target.surface == "in-app" }
    built.files.getValue("blobs/${entry.sha256}.rc")
  }

  /** The banner with a runtime shader defined in it. */
  val bannerWithShader: ByteString = RcDocumentCodec.decode(banner.toByteArray(), RcWireLimits()).let { d ->
    RcDocumentCodec.encode(d.copy(operations = listOf(RcTextData(9001, "half4 main(float2 p) { return half4(1); }"), RcShaderData(9002, 9001, emptyMap(), emptyMap(), emptyMap())) + d.operations)).toByteString()
  }

  /** The banner with image bytes in it. */
  val bannerWithPixels: ByteString = RcDocumentCodec.decode(banner.toByteArray(), RcWireLimits()).let { d ->
    RcDocumentCodec.encode(d.copy(operations = listOf(RcBitmapData(9003, 1, 1, RcBitmapData.TYPE_RAW8888, RcBitmapData.ENCODING_INLINE, byteArrayOf(0, 0, 0, 0))) + d.operations)).toByteString()
  }

  fun signature(bytes: ByteString, contract: String = "promo/banner@1"): String {
    val sha = bytes.sha256().hex()
    val sig = Signature.getInstance("Ed25519").run { initSign(pair.private); update(TemplateSignatures.message(contract, sha).toByteArray()); sign() }
    return """{"keyId":"app","signature":"${Base64.getEncoder().encodeToString(sig)}"}"""
  }
}

/** Shared: a banner whose document is the [template] JSON the agent sent. */
@OptIn(ExperimentalTestApi::class)
open class InlineTestSurface(documents: DocumentAdmission?, decider: ee.schimke.livery.client.Decider? = null) : LiveryA2uiTestSurface(documents, decider) {
  fun components(template: String) =
    """
    {"version":"v0.9","updateComponents":{"surfaceId":"$SURFACE","components":[
      {"id":"root","component":"PromoBanner","headline":"Try Premium free","cta":"Start trial","template":$template}
    ]}}
    """.trimIndent()

  fun inline(bytes: ByteString, signature: String? = null) =
    """{"inline":"${bytes.base64()}"${signature?.let { ""","signature":$it""" } ?: ""}}"""

  /** Plays it, and returns the design id its impression names. */
  fun ComposeUiTest.plays(template: String): String? {
    send(create, components(template))
    show()
    return events.first { it.type == TemplateEvent.Type.Impression }.designId
  }

  /** Refuses it: the agent is told why, and nothing draws in its place. */
  fun ComposeUiTest.refuses(template: String): String {
    send(create, components(template))
    setContent { MaterialTheme { A2uiSurface(surfaceModel = surface(), transitionSpec = null) } }
    waitUntil(timeoutMillis = 10_000) { outbound.any { it is A2uiClientErrorMessage } }
    assertTrue(events.none { it.type == TemplateEvent.Type.Impression }, "no other template draws instead (§5.3)")
    return outbound.filterIsInstance<A2uiClientErrorMessage>().first().message
  }
}

/** An app that allows unsigned promo documents, and shaders in signed ones. */
@OptIn(ExperimentalTestApi::class)
val InlineDocumentsA2uiTest by testSuite {
  testFixture { InlineTestSurface( DocumentAdmission(JavaCrypto, listOf(InlineFixtures.key), signedFeatures = setOf(RiskyFeature.Shaders), agentBytes = AgentBytesPolicy(setOf("promo/"))), ) } closeWith { close() } asContextForEach {
    test("unsigned bytes play under the apps policy") {
      runComposeUiTest {
        assertEquals("a2ui:unsigned", plays(inline(InlineFixtures.banner)), "its events say they were unsigned")
      }
    }

    test("unsigned bytes never use a shader") {
      runComposeUiTest {
        val why = refuses(inline(InlineFixtures.bannerWithShader))
        assertTrue("an unsigned document may not use [shaders]" in why, why)
      }
    }

    test("signed bytes use the shader the app opted into") {
      runComposeUiTest {
        assertEquals("a2ui:signed:app", plays(inline(InlineFixtures.bannerWithShader, InlineFixtures.signature(InlineFixtures.bannerWithShader))))
      }
    }

    test("signed bytes still use only what the app opted into") {
      runComposeUiTest {
        val why = refuses(inline(InlineFixtures.bannerWithPixels, InlineFixtures.signature(InlineFixtures.bannerWithPixels)))
        assertTrue("uses [embedded-images], which the app hasn't allowed for signed documents" in why, why)
      }
    }

    test("a signature for other bytes is refused") {
      runComposeUiTest {
        val why = refuses(inline(InlineFixtures.bannerWithShader, InlineFixtures.signature(InlineFixtures.banner)))
        assertTrue("signature: bad signature" in why, why)
      }
    }

    test("a malformed template is refused not answered with a catalog design") {
      runComposeUiTest {
        assertTrue("template needs inline" in refuses("""{"inline":3}"""))
      }
    }

    test("a template that isnt an object is refused") {
      runComposeUiTest {
        assertTrue("template must be" in refuses("\"banner-classic\""))
      }
    }

    test("a malformed signature is refused not taken as unsigned") {
      runComposeUiTest {
        // This app plays unsigned promo documents, so reading the bad signature as "none" would play it.
        val why = refuses(inline(InlineFixtures.banner, "\"invalid\""))
        assertTrue("signature must be" in why, why)
      }
    }

    test("a signature with a non string alg is refused") {
      runComposeUiTest {
        assertTrue("alg must be a string" in refuses(inline(InlineFixtures.banner, """{"keyId":"app","signature":"x","alg":7}""")))
      }
    }

    test("a different document is admitted afresh") {
      runComposeUiTest {
        // The same component, first a plain document, then one with a shader: the second is checked
        // on its own, and an unsigned shader is refused even though the first one played.
        send(create, components(inline(InlineFixtures.banner)))
        show()
        send(components(inline(InlineFixtures.bannerWithShader)))
        waitUntil(timeoutMillis = 10_000) { outbound.any { it is A2uiClientErrorMessage } }
        assertTrue(outbound.filterIsInstance<A2uiClientErrorMessage>().any { "an unsigned document may not use [shaders]" in it.message })
      }
    }

    test("the agents data still passes the contract") {
      runComposeUiTest {
        send(create, components(inline(InlineFixtures.banner)).replace("\"Try Premium free\"", "\"" + "x".repeat(41) + "\""))
        setContent { MaterialTheme { A2uiSurface(surfaceModel = surface(), transitionSpec = null) } }
        waitUntil(timeoutMillis = 10_000) { outbound.any { it is A2uiClientErrorMessage } }
        assertTrue(outbound.filterIsInstance<A2uiClientErrorMessage>().any { "headline" in it.message })
      }
    }
  }
}

/** An app with no document policy: nothing the agent sends plays, signed or not. */
@OptIn(ExperimentalTestApi::class)
val InlineDocumentsOffA2uiTest by testSuite {
  testFixture { InlineTestSurface(null) } closeWith { close() } asContextForEach {
    test("no document plays without the policy") {
      runComposeUiTest {
        val why = refuses(inline(InlineFixtures.banner, InlineFixtures.signature(InlineFixtures.banner)))
        assertTrue("the app accepts no documents sent with a message" in why, why)
      }
    }
  }
}

/** Signed documents are trusted, but with no risky features opted into. */
@OptIn(ExperimentalTestApi::class)
val InlineDocumentsSignedOnlyA2uiTest by testSuite {
  testFixture { InlineTestSurface(DocumentAdmission(JavaCrypto, listOf(InlineFixtures.key))) } closeWith { close() } asContextForEach {
    test("unsigned bytes are refused without an agent policy") {
      runComposeUiTest {
        assertTrue("unsigned documents are not allowed" in refuses(inline(InlineFixtures.banner)))
      }
    }

    test("a shader needs the apps opt in even when signed") {
      runComposeUiTest {
        val why = refuses(inline(InlineFixtures.bannerWithShader, InlineFixtures.signature(InlineFixtures.bannerWithShader)))
        assertTrue("uses [shaders], which the app hasn't allowed for signed documents" in why, why)
      }
    }

    test("a plain signed document plays") {
      runComposeUiTest {
        assertEquals("a2ui:signed:app", plays(inline(InlineFixtures.banner, InlineFixtures.signature(InlineFixtures.banner))))
      }
    }
  }
}

/** Exact catalog documents need no inline-document policy, including on an offline first launch. */
@OptIn(ExperimentalTestApi::class)
val NamedDocumentsA2uiTest by testSuite {
  testFixture { InlineTestSurface(null) } closeWith { close() } asContextForEach {
    test("exact bundled document plays") {
      runComposeUiTest {
        val sha = InlineFixtures.banner.sha256().hex()
        assertEquals("banner-classic", plays("""{"sha256":"$sha"}"""))
      }
    }

    test("missing hash never draws another design") {
      runComposeUiTest {
        assertTrue("named document" in refuses("""{"sha256":"${"0".repeat(64)}"}"""))
      }
    }
  }
}

/** Holds the decision the test answers. */
private class DeferredDecision : ee.schimke.livery.client.Decider {
  val answer = kotlinx.coroutines.CompletableDeferred<ee.schimke.livery.protocol.Decision?>()
  val requests = mutableListOf<ee.schimke.livery.client.DecisionRequest>()
  override suspend fun decide(placement: String, context: ee.schimke.livery.client.DecisionContext) = null
  override suspend fun decide(request: ee.schimke.livery.client.DecisionRequest): ee.schimke.livery.protocol.Decision? {
    requests += request
    return answer.await()
  }
}

private class QuerySurface(val remote: DeferredDecision) : InlineTestSurface(null, remote)

@OptIn(ExperimentalTestApi::class)
val QueryDocumentsA2uiTest by testSuite {
  testFixture { QuerySurface(DeferredDecision()) } closeWith { close() } asContextForEach {
    test("automatic draws while the decision waits then the server data arrives") {
      runComposeUiTest {
        send(create, components("""{"query":{"offer":"sale"}}"""))
        show()
        onNodeWithText("Try Premium free").assertExists()
        assertTrue(!remote.answer.isCompleted, "rendering did not wait for the server")
        assertEquals("promo/banner@1", remote.requests.single().query.contract)
        remote.answer.complete(ee.schimke.livery.protocol.Decision("chat", "server:1",
          ee.schimke.livery.protocol.TemplateRef(designId = "banner-classic"),
          kotlinx.serialization.json.Json.parseToJsonElement("""{"headline":"Server offer","cta":"Go"}""") as kotlinx.serialization.json.JsonObject))
        waitUntil(timeoutMillis = 10_000) { events.any { it.type == TemplateEvent.Type.Impression && it.decisionId == "server:1" } }
        onNodeWithText("Server offer").assertExists()
      }
    }
  }
}
