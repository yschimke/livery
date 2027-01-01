package ee.schimke.livery.client

import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import okio.Buffer
import okio.ByteString

internal actual fun ed25519Verifies(publicKey: ByteString, message: ByteString, signature: ByteString): Boolean {
  val spec = Buffer().write(JavaCrypto.ED25519_X509_PREFIX).write(publicKey).readByteArray()
  val key = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(spec))
  return Signature.getInstance("Ed25519").run { initVerify(key); update(message.toByteArray()); verify(signature.toByteArray()) }
}
