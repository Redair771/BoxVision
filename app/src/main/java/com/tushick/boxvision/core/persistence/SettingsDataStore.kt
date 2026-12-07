package com.tushick.boxvision.core.persistence

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.tushick.boxvision.core.model.StudioAccentPreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.boxVisionSettingsStore: DataStore<Preferences> by preferencesDataStore(
  name = "boxvision_studio_settings"
)

enum class SnapStrength(val label: String, val searchRadiusNorm: Int) {
  OFF("Off", 0),
  GENTLE("Gentle", 10),
  STRONG("Strong", 18)
}

data class StudioPreferences(
  val accentPreset: StudioAccentPreset = StudioAccentPreset.ELECTRIC_CYAN,
  val reducedMotion: Boolean = false,
  val loupeEnabled: Boolean = true,
  val snapStrength: SnapStrength = SnapStrength.GENTLE,
  val showGridGuides: Boolean = true,
  val oneHandedMode: Boolean = true,
  val favoriteThemeIds: Set<String> = setOf("01", "02", "13", "18"),
  val recentThemeIds: List<String> = listOf("02", "01", "13"),
  val favoriteBuiltInPresetIds: Set<String> = DEFAULT_BUILTIN_FAVORITE_PRESETS
) {
  companion object {
    val DEFAULT_BUILTIN_FAVORITE_PRESETS = setOf("builtin_vfd_studio", "builtin_tungsten_rack")
  }
}

class SettingsDataStore(context: Context) {
  private val dataStore = context.applicationContext.boxVisionSettingsStore

  private object Keys {
    val ACCENT_PRESET = stringPreferencesKey("accent_preset")
    val REDUCED_MOTION = booleanPreferencesKey("reduced_motion")
    val LOUPE_ENABLED = booleanPreferencesKey("loupe_enabled")
    val SNAP_STRENGTH = stringPreferencesKey("snap_strength")
    val GRID_GUIDES = booleanPreferencesKey("grid_guides")
    val ONE_HANDED_MODE = booleanPreferencesKey("one_handed_mode")
    val FAVORITE_THEMES = stringPreferencesKey("favorite_themes")
    val RECENT_THEMES = stringPreferencesKey("recent_themes")
    val FAVORITE_BUILTIN_PRESETS = stringPreferencesKey("favorite_builtin_presets")
  }

  val preferencesFlow: Flow<StudioPreferences> = dataStore.data.map { prefs ->
    val accent = StudioAccentPreset.entries.firstOrNull {
      it.id == prefs[Keys.ACCENT_PRESET]
    } ?: StudioAccentPreset.ELECTRIC_CYAN
    val snap = runCatching {
      SnapStrength.valueOf(prefs[Keys.SNAP_STRENGTH] ?: SnapStrength.GENTLE.name)
    }.getOrDefault(SnapStrength.GENTLE)
    val favs = prefs[Keys.FAVORITE_THEMES]
      ?.split(",")
      ?.filter { it.isNotBlank() }
      ?.toSet()
      ?: setOf("01", "02", "13", "18")
    val recents = prefs[Keys.RECENT_THEMES]
      ?.split(",")
      ?.filter { it.isNotBlank() }
      ?: listOf("02", "01", "13")
    val favBuiltInPresets = prefs[Keys.FAVORITE_BUILTIN_PRESETS]
      ?.split(",")
      ?.filter { it.isNotBlank() }
      ?.toSet()
      ?: StudioPreferences.DEFAULT_BUILTIN_FAVORITE_PRESETS
    StudioPreferences(
      accentPreset = accent,
      reducedMotion = prefs[Keys.REDUCED_MOTION] ?: false,
      loupeEnabled = prefs[Keys.LOUPE_ENABLED] ?: true,
      snapStrength = snap,
      showGridGuides = prefs[Keys.GRID_GUIDES] ?: true,
      oneHandedMode = prefs[Keys.ONE_HANDED_MODE] ?: true,
      favoriteThemeIds = favs,
      recentThemeIds = recents,
      favoriteBuiltInPresetIds = favBuiltInPresets
    )
  }

  suspend fun setAccentPreset(preset: StudioAccentPreset) {
    dataStore.edit { it[Keys.ACCENT_PRESET] = preset.id }
  }

  suspend fun setReducedMotion(enabled: Boolean) {
    dataStore.edit { it[Keys.REDUCED_MOTION] = enabled }
  }

  suspend fun setLoupeEnabled(enabled: Boolean) {
    dataStore.edit { it[Keys.LOUPE_ENABLED] = enabled }
  }

  suspend fun setSnapStrength(strength: SnapStrength) {
    dataStore.edit { it[Keys.SNAP_STRENGTH] = strength.name }
  }

  suspend fun setGridGuides(show: Boolean) {
    dataStore.edit { it[Keys.GRID_GUIDES] = show }
  }

  suspend fun setOneHandedMode(enabled: Boolean) {
    dataStore.edit { it[Keys.ONE_HANDED_MODE] = enabled }
  }

  suspend fun toggleFavoriteTheme(themeId: String) {
    dataStore.edit { prefs ->
      val current = prefs[Keys.FAVORITE_THEMES]
        ?.split(",")
        ?.filter { it.isNotBlank() }
        ?.toMutableSet()
        ?: mutableSetOf("01", "02", "13", "18")
      if (!current.add(themeId)) current.remove(themeId)
      prefs[Keys.FAVORITE_THEMES] = current.joinToString(",")
    }
  }

  suspend fun recordRecentTheme(themeId: String) {
    dataStore.edit { prefs ->
      val current = prefs[Keys.RECENT_THEMES]
        ?.split(",")
        ?.filter { it.isNotBlank() }
        ?.toMutableList()
        ?: mutableListOf()
      current.remove(themeId)
      current.add(0, themeId)
      prefs[Keys.RECENT_THEMES] = current.take(6).joinToString(",")
    }
  }

  suspend fun toggleFavoriteBuiltInPreset(presetId: String) {
    dataStore.edit { prefs ->
      val current = prefs[Keys.FAVORITE_BUILTIN_PRESETS]
        ?.split(",")
        ?.filter { it.isNotBlank() }
        ?.toMutableSet()
        ?: StudioPreferences.DEFAULT_BUILTIN_FAVORITE_PRESETS.toMutableSet()
      if (!current.add(presetId)) current.remove(presetId)
      prefs[Keys.FAVORITE_BUILTIN_PRESETS] = current.joinToString(",")
    }
  }
}
