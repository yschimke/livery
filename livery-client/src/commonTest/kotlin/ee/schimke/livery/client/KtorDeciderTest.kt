package ee.schimke.livery.client

import de.infix.testBalloon.framework.core.testSuite
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.serialization.json.*
import kotlin.test.*

val KtorDeciderTest by testSuite {
  test("posts only to the app endpoint with device query and agent params") {
    val http = HttpClient(MockEngine { req ->
      assertEquals("https://app.example/v1/decisions/query", req.url.toString())
      assertEquals(HttpMethod.Post, req.method)
      val received = Json.decodeFromString(DecisionRequest.serializer(), (req.body as TextContent).text)
      assertEquals(request, received)
      respond("""{"placement":"chat","decisionId":"server:1","template":{"designId":"banner"},"data":{},"future":true}""")
    })
    assertEquals("server:1", KtorDecider("https://app.example/v1/decisions/query", http).decide(request)?.decisionId)
  }

  testSuite("no decision comes from") {
    fun case(name: String, status: HttpStatusCode, body: String, headers: Headers = Headers.Empty) = test(name) {
      var calls = 0
      val http = HttpClient(MockEngine { calls++; respond(body, status, headers) }) { followRedirects = true }
      assertNull(KtorDecider("https://app.example/decide", http, maxBytes = 32).decide(request))
      assertEquals(1, calls, "no redirect is contacted")
    }
    case("a redirect", HttpStatusCode.Found, "", headersOf(HttpHeaders.Location, "https://agent.invalid/"))
    case("an empty response", HttpStatusCode.NoContent, "")
    case("malformed JSON", HttpStatusCode.OK, "not json")
    case("a body over the limit", HttpStatusCode.OK, " ".repeat(100))
    case("a declared length over the limit", HttpStatusCode.OK, "{}", headersOf(HttpHeaders.ContentLength, "1000000"))
  }

  test("existing deciders need no query implementation") {
    assertNull(Decider { _, _ -> error("placement API must not receive a contract query") }.decide(request))
  }
}

private val request = DecisionRequest(TemplateQuery("promo/banner@1", Fx.inApp, widthDp = 360, theme = "dark", minor = 2),
  buildJsonObject { put("url", "https://agent.invalid/"); put("offer", "sale") }, DecisionContext(1, "test", "en-GB", 4, "app-id"))
