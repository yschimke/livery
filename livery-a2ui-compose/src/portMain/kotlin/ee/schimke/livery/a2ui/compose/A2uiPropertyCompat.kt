package ee.schimke.livery.a2ui.compose

import androidx.a2ui.compose.runtime.A2uiComponentProperties
import androidx.a2ui.compose.runtime.A2uiProperty
import androidx.a2ui.compose.runtime.DynamicA2uiProperty
import androidx.a2ui.compose.runtime.StaticA2uiProperty

// The Compose Multiplatform port (a2ui-cmp 1.0.0-alpha01-cmp02) still uses the alpha01 names
// dynamicValue and nested; androidMain maps these to alpha03's dynamicAny and nestedObject.
internal fun a2uiDynamicAny(key: String, required: Boolean, description: String?): DynamicA2uiProperty<Any> =
  A2uiProperty.dynamicValue(key, required, description)

internal fun a2uiNestedObject(
  key: String,
  properties: List<A2uiProperty<*>>,
  description: String?,
  isAdditionalPropertiesAllowed: Boolean,
): StaticA2uiProperty<A2uiComponentProperties> =
  A2uiProperty.nested(
    key,
    properties = properties,
    description = description,
    isAdditionalPropertiesAllowed = isAdditionalPropertiesAllowed,
  )
