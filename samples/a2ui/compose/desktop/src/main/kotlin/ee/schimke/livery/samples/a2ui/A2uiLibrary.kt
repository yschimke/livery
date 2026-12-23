package ee.schimke.livery.samples.a2ui

import androidx.a2ui.compose.ui.A2uiCatalog
import androidx.a2ui.compose.ui.A2uiMessageProcessor
import androidx.a2ui.model.catalog.functions.A2uiLocaleProvider
import androidx.a2ui.model.processor.A2uiMessageProcessor
import androidx.compose.material3.a2ui.catalog.MaterialA2uiBasicCatalogV1Defaults
import androidx.compose.material3.a2ui.catalog.materialA2uiBasicCatalogV1

// What differs between the port's A2UI release and the AndroidX one the Android app uses.

internal fun messageProcessor(catalog: A2uiCatalog): A2uiMessageProcessor = A2uiMessageProcessor(catalogs = listOf(catalog))

/** A2UI's own components. Images, video and audio need a loader or player from the app; this agent sends none. */
internal fun basicCatalog(): A2uiCatalog = materialA2uiBasicCatalogV1(
  image = MaterialA2uiBasicCatalogV1Defaults.image { _, _, _, _, _ -> },
  video = MaterialA2uiBasicCatalogV1Defaults.video { _, _, _ -> },
  audioPlayer = MaterialA2uiBasicCatalogV1Defaults.audioPlayer { _, _, _, _ -> },
  urlOpener = {},
  messageFormatter = { pattern, _, _ -> pattern },
  localeProvider = A2uiLocaleProvider.Default,
)
