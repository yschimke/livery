package ee.schimke.livery.a2ui.compose

import androidx.a2ui.compose.runtime.A2uiComponentProperties
import androidx.a2ui.compose.runtime.A2uiProperty
import androidx.a2ui.compose.runtime.DynamicA2uiProperty
import androidx.a2ui.compose.runtime.StaticA2uiProperty

// AndroidX A2UI 1.0.0-alpha03 renamed dynamicValue -> dynamicAny and nested -> nestedObject.
// Once yschimke/a2ui-catalog ports 1.0.0-alpha03 to portMain, these helpers can be inlined.
internal fun a2uiDynamicAny(key: String, required: Boolean, description: String?): DynamicA2uiProperty<Any> =
  A2uiProperty.dynamicAny(key, required, description)

internal fun a2uiNestedObject(
  key: String,
  properties: List<A2uiProperty<*>>,
  description: String?,
  isAdditionalPropertiesAllowed: Boolean,
): StaticA2uiProperty<A2uiComponentProperties> =
  A2uiProperty.nestedObject(
    key,
    properties = properties,
    description = description,
    isAdditionalPropertiesAllowed = isAdditionalPropertiesAllowed,
  )
