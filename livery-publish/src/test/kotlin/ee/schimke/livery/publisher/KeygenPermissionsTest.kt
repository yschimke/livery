package ee.schimke.livery.publisher

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KeygenPermissionsTest {
  @Test fun privateKeyFileIsCreatedWithOwnerOnlyPermissions() {
    val dir = Files.createTempDirectory("keygen-perms").toFile()
    val keyFile = File(dir, "publisher.key")
    val k = Signing.generate()
    writePrivateKeyFile(keyFile, k.privatePkcs8Base64 + "\n")

    assertEquals(k.privatePkcs8Base64 + "\n", keyFile.readText())
    val perms = Files.getPosixFilePermissions(keyFile.toPath())
    assertEquals(
      setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
      perms,
      "private key file must be 0600, got $perms",
    )
  }

  @Test fun overwritingBroadlyReadableKeyFileResetsPermissionsTo0600() {
    val dir = Files.createTempDirectory("keygen-perms-overwrite").toFile()
    val keyFile = File(dir, "existing.key")
    keyFile.writeText("old\n")
    Files.setPosixFilePermissions(
      keyFile.toPath(),
      setOf(
        PosixFilePermission.OWNER_READ,
        PosixFilePermission.OWNER_WRITE,
        PosixFilePermission.GROUP_READ,
        PosixFilePermission.OTHERS_READ,
      ),
    )

    val k = Signing.generate()
    writePrivateKeyFile(keyFile, k.privatePkcs8Base64 + "\n")

    assertEquals(k.privatePkcs8Base64 + "\n", keyFile.readText())
    val perms = Files.getPosixFilePermissions(keyFile.toPath())
    assertEquals(
      setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
      perms,
    )
    assertTrue(keyFile.isFile)
  }
}
