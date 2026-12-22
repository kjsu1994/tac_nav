package com.tacnav

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.settingsData by preferencesDataStore("settings")

enum class ThemeMode(val label: String) { SYSTEM("시스템"), LIGHT("주간"), DARK("야간") }

enum class AppLanguage(val label: String) { KO("한국어"), EN("English") }

enum class MapLanguage(val label: String, val fields: List<String>) {
    KO("한국어", listOf("name:ko", "name:en", "name")),
    EN("English", listOf("name:en", "name", "name:ko")),
    LOCAL("현지 원문", listOf("name", "name:en", "name:ko")),
    JA("日本語", listOf("name:ja", "name:en", "name")),
    ZH("中文(简)", listOf("name:zh-Hans", "name:en", "name")),
    RU("Русский", listOf("name:ru", "name:en", "name")),
}

data class AppSettings(
    val coordinateFormat: CoordinateFormat = CoordinateFormat.DD,
    val mgrsDigits: Int = 5,
    val showMils: Boolean = true,
    val northReference: NorthReference = NorthReference.TRUE,
    val autoNorth: Boolean = true,
    val theme: ThemeMode = ThemeMode.DARK,
    val appLanguage: AppLanguage = AppLanguage.KO,
    val mapLanguage: MapLanguage = MapLanguage.KO,
    val trackIntervalSeconds: Int = 5,
    val showGrid: Boolean = true,
    val keepScreenOn: Boolean = false,
    val activeMap: String = BUILT_IN_MAP_ID,
    val overlayOpacity: Float = 1.0f,
    val showVectorOverlay: Boolean = true,
    val allowMapRotation: Boolean = true,
    val ecoMode: Boolean = false,
    val proximityMeters: Int = 0,
    val lastLat: Double? = null,
    val lastLon: Double? = null,
    val lastZoom: Double? = null,
)

class SettingsStore(context: Context) {
    private val store = context.settingsData
    private fun <T : Enum<T>> enumValue(values: Array<T>, value: String?, default: T) =
        values.firstOrNull { it.name == value } ?: default

    private fun decode(p: Preferences): AppSettings {
        val lat = p[doublePreferencesKey("lastLat")]?.takeIf { it.isFinite() && it in -80.0..84.0 }
        val lon = p[doublePreferencesKey("lastLon")]?.takeIf { it.isFinite() && it in -180.0..180.0 }
        val zoom = p[doublePreferencesKey("lastZoom")]?.takeIf { it.isFinite() && it in 0.0..20.0 }
        return AppSettings(
            coordinateFormat = enumValue(CoordinateFormat.entries.toTypedArray(), p[stringPreferencesKey("format")], CoordinateFormat.DD),
            mgrsDigits = (p[intPreferencesKey("digits")] ?: 5).coerceIn(1, 5),
            showMils = p[booleanPreferencesKey("mils")] ?: true,
            northReference = enumValue(NorthReference.entries.toTypedArray(), p[stringPreferencesKey("north")], NorthReference.TRUE),
            autoNorth = p[booleanPreferencesKey("autoNorth")] ?: true,
            theme = enumValue(ThemeMode.entries.toTypedArray(), p[stringPreferencesKey("theme")], ThemeMode.DARK),
            appLanguage = enumValue(AppLanguage.entries.toTypedArray(), p[stringPreferencesKey("appLanguage")], AppLanguage.KO),
            mapLanguage = enumValue(MapLanguage.entries.toTypedArray(), p[stringPreferencesKey("mapLanguage")], MapLanguage.KO),
            trackIntervalSeconds = (p[intPreferencesKey("interval")] ?: 5).takeIf { it in listOf(1, 5, 10, 30) } ?: 5,
            showGrid = p[booleanPreferencesKey("grid")] ?: true,
            keepScreenOn = p[booleanPreferencesKey("screen")] ?: false,
            activeMap = p[stringPreferencesKey("map")] ?: BUILT_IN_MAP_ID,
            overlayOpacity = (p[floatPreferencesKey("overlayOpacity")] ?: 1.0f).coerceIn(0.2f, 1.0f),
            showVectorOverlay = p[booleanPreferencesKey("showVectorOverlay")] ?: true,
            allowMapRotation = p[booleanPreferencesKey("allowMapRotation")] ?: true,
            ecoMode = p[booleanPreferencesKey("ecoMode")] ?: false,
            proximityMeters = (p[intPreferencesKey("proximityMeters")] ?: 0).takeIf { it in listOf(0, 50, 100, 200, 500) } ?: 0,
            lastLat = lat,
            lastLon = lon,
            lastZoom = zoom,
        )
    }

    val flow = store.data.catch { if (it is IOException) emit(emptyPreferences()) else throw it }.map(::decode)
    suspend fun save(s: AppSettings) { store.edit { write(it, s) } }
    suspend fun update(change: (AppSettings) -> AppSettings) { store.edit { write(it, change(decode(it))) } }

    suspend fun saveCamera(lat: Double, lon: Double, zoom: Double) {
        if (!lat.isFinite() || !lon.isFinite() || !zoom.isFinite()) return
        if (lat !in -80.0..84.0 || lon !in -180.0..180.0 || zoom !in 0.0..20.0) return
        store.edit {
            it[doublePreferencesKey("lastLat")] = lat
            it[doublePreferencesKey("lastLon")] = lon
            it[doublePreferencesKey("lastZoom")] = zoom
        }
    }

    private fun write(p: MutablePreferences, s: AppSettings) {
        p[stringPreferencesKey("format")] = s.coordinateFormat.name
        p[intPreferencesKey("digits")] = s.mgrsDigits.coerceIn(1, 5)
        p[booleanPreferencesKey("mils")] = s.showMils
        p[stringPreferencesKey("north")] = s.northReference.name
        p[booleanPreferencesKey("autoNorth")] = s.autoNorth
        p[stringPreferencesKey("theme")] = s.theme.name
        p[stringPreferencesKey("appLanguage")] = s.appLanguage.name
        p[stringPreferencesKey("mapLanguage")] = s.mapLanguage.name
        p[intPreferencesKey("interval")] = s.trackIntervalSeconds
        p[booleanPreferencesKey("grid")] = s.showGrid
        p[booleanPreferencesKey("screen")] = s.keepScreenOn
        p[stringPreferencesKey("map")] = s.activeMap
        p[floatPreferencesKey("overlayOpacity")] = s.overlayOpacity.coerceIn(0.2f, 1.0f)
        p[booleanPreferencesKey("showVectorOverlay")] = s.showVectorOverlay
        p[booleanPreferencesKey("allowMapRotation")] = s.allowMapRotation
        p[booleanPreferencesKey("ecoMode")] = s.ecoMode
        p[intPreferencesKey("proximityMeters")] = s.proximityMeters
        if (s.lastLat != null && s.lastLon != null && s.lastZoom != null) {
            p[doublePreferencesKey("lastLat")] = s.lastLat
            p[doublePreferencesKey("lastLon")] = s.lastLon
            p[doublePreferencesKey("lastZoom")] = s.lastZoom
        }
    }
}
