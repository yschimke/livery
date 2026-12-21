package ee.schimke.livery.publisher

import ee.schimke.livery.protocol.InstallPolicy
import ee.schimke.livery.protocol.Manifest
import kotlinx.serialization.Serializable

/** Unique uncompressed blobs across all targets. Excludes manifest, signature and review images. */
@Serializable
data class DownloadSize(
  val initialBytes: Long,
  val updateBytes: Long?,
  val optionalBytes: Long,
  val largest: List<String>,
) {
  fun summary(): String = "All targets · initial $initialBytes B · update " +
    (updateBytes?.let { "$it B" } ?: "unknown") + " · optional $optionalBytes B"

  internal companion object {
    fun compare(old: Manifest?, new: Manifest): DownloadSize {
      fun blobs(m: Manifest, includeOptional: Boolean): Map<String, Pair<String, Long>> = buildMap {
        fun asset(sha: String) {
          val a = m.asset(sha) ?: return
          put(sha, (a.font?.family ?: a.name ?: a.fileName) to a.bytes)
        }
        val live = m.designs.filter { !it.revoked && (includeOptional || it.install == InstallPolicy.Always) }
          .map { it.id }.toSet()
        for (t in m.templates) {
          if (t.revoked || t.designId !in live) continue
          put(t.sha256, "${t.designId}/${t.target.container ?: t.target.surface} ${t.sha256.take(8)}" to t.bytes)
          t.assets.forEach(::asset)
        }
        m.themes.forEach { it.assets.forEach(::asset) }
      }
      val initial = blobs(new, false)
      val all = blobs(new, true)
      val previous = old?.let { blobs(it, false) }
      return DownloadSize(
        initial.values.sumOf { it.second },
        previous?.let { (initial - it.keys).values.sumOf { blob -> blob.second } },
        (all - initial.keys).values.sumOf { it.second },
        all.values.sortedByDescending { it.second }.take(5).map { (name, bytes) -> "$name ($bytes B)" },
      )
    }
  }
}
