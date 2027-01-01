package ee.schimke.livery.client

import com.google.crypto.tink.subtle.Ed25519Verify
import okio.ByteString

/** Tink's: Android has a `Signature` for Ed25519 from 13, but no `KeyFactory` that reads a raw public key before 17. */
internal actual fun ed25519Verifies(publicKey: ByteString, message: ByteString, signature: ByteString): Boolean {
  Ed25519Verify(publicKey.toByteArray()).verify(signature.toByteArray(), message.toByteArray())
  return true
}
