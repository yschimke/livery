package ee.schimke.livery.publisher

import ee.schimke.livery.client.DevelopmentKey

/**
 * The private half of [DevelopmentKey], published on purpose so any build can sign a development
 * catalog (`livery build --dev-key`). Never sign anything that real users' apps should trust with it.
 */
object DevelopmentSigningKey {
  const val KEY_ID: String = DevelopmentKey.KEY_ID

  /** PKCS#8, base64: the format `livery keygen` writes to `<name>.key`. */
  const val PRIVATE_KEY: String = "MC4CAQAwBQYDK2VwBCIEIKl0N8T/B6ERBEVbfyJsUeVTBr3JWWyzfHyAkOzYJamE"
}
