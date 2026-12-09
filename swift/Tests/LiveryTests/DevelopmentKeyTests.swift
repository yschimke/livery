import Foundation
import XCTest
@testable import Livery

/// The development key is the same key in every port: `DevelopmentKey` in Kotlin.
final class DevelopmentKeyTests: XCTestCase {
  func testTheDevelopmentKeyIsLiverysPublishedKey() {
    XCTAssertEqual(TrustedKey.development.keyId, "livery-development")
    XCTAssertEqual(TrustedKey.development.publicKey.count, 32)
    XCTAssertEqual(TrustedKey.development.publicKey.base64EncodedString(), "PT63XpujRrGmKje4SKqE0SIijfivy5L9sJVABYsiAiI=")
    XCTAssertTrue(TrustedKey.development.contractPrefixes.isEmpty)
  }
}
