package com.heider.tv.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.heiderDataStore by preferencesDataStore(name = "heider_tv_session")

data class CustomVodRecord(
    val id: String,
    val category: String,
    val seriesName: String,
    val title: String,
    val streamUrl: String
)

class SessionPreferences(private val context: Context) {

    private companion object {
        val KEY_USERNAME = stringPreferencesKey("username")
        val KEY_FIXED_LOGGED_IN = booleanPreferencesKey("fixed_access_logged_in")
        val KEY_PLAYLIST_URLS = stringPreferencesKey("playlist_urls")
        val KEY_PLAYLIST_URL = stringPreferencesKey("playlist_url")
        val KEY_ACTIVE_SERVER_SLOT = intPreferencesKey("active_server_slot")
        val KEY_LAST_WATCHED_KEY = stringPreferencesKey("last_watched_key")
        val KEY_PLAYBACK_POSITIONS = stringPreferencesKey("playback_positions")
        val KEY_CUSTOM_VOD_ITEMS = stringPreferencesKey("custom_vod_items")
    }

    val username: Flow<String> = context.heiderDataStore.data.map { prefs ->
        prefs[KEY_USERNAME].orEmpty()
    }

    val isLoggedIn: Flow<Boolean> = context.heiderDataStore.data.map { prefs ->
        prefs[KEY_FIXED_LOGGED_IN] ?: false
    }

    val activeServerSlot: Flow<Int> = context.heiderDataStore.data.map { prefs ->
        prefs[KEY_ACTIVE_SERVER_SLOT] ?: 0
    }

    val lastWatchedKey: Flow<String> = context.heiderDataStore.data.map { prefs ->
        prefs[KEY_LAST_WATCHED_KEY].orEmpty()
    }

    val playlistUrls: Flow<List<String>> = context.heiderDataStore.data.map { prefs ->
        val rawMulti = prefs[KEY_PLAYLIST_URLS].orEmpty()
        val source = rawMulti.ifBlank { prefs[KEY_PLAYLIST_URL].orEmpty() }
        source.lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()
    }

    val playlistUrl: Flow<String> = playlistUrls.map { list ->
        list.firstOrNull().orEmpty()
    }

    val playbackPositions: Flow> = context.heiderDataStore.data.map { prefs ->
        parsePositions(prefs[KEY_PLAYBACK_POSITIONS].orEmpty())
    }

    val customVodItems: Flow<List<CustomVodRecord>> = context.heiderDataStore.data.map { prefs ->
        parseCustomVod(prefs[KEY_CUSTOM_VOD_ITEMS].orEmpty())
    }

    suspend fun setFixedLoggedIn(loggedIn: Boolean, username: String = "") {
        context.heiderDataStore.edit { prefs ->
            prefs[KEY_FIXED_LOGGED_IN] = loggedIn
            if (loggedIn && username.isNotBlank()) {
                prefs[KEY_USERNAME] = username.trim()
            } else if (!loggedIn) {
                prefs.remove(KEY_USERNAME)
            }
        }
    }

    suspend fun setActiveServerSlot(slot: Int) {
        context.heiderDataStore.edit { prefs ->
            prefs[KEY_ACTIVE_SERVER_SLOT] = slot
        }
    }

    suspend fun saveLastWatchedKey(key: String) {
        context.heiderDataStore.edit { prefs ->
            if (key.isBlank()) {
                prefs.remove(KEY_LAST_WATCHED_KEY)
            } else {
                prefs[KEY_LAST_WATCHED_KEY] = key
            }
        }
    }

    suspend fun savePlaybackPosition(mediaUrl: String, positionMs: Long) {
        val cleanUrl = mediaUrl.trim()
        if (cleanUrl.isBlank()) return
        context.heiderDataStore.edit { prefs ->
            val map = parsePositions(prefs[KEY_PLAYBACK_POSITIONS].orEmpty()).toMutableMap()
            if (positionMs < 3_000L) {
                map.remove(cleanUrl)
            } else {
                map[cleanUrl] = positionMs
            }
            val trimmedEntries = map.entries.toList().takeLast(80)
            prefs[KEY_PLAYBACK_POSITIONS] = trimmedEntries.joinToString("\n") {
                "${it.key}||${it.value}"
            }
        }
    }

    suspend fun addCustomVodItem(record: CustomVodRecord) {
        context.heiderDataStore.edit { prefs ->
            val current = parseCustomVod(prefs[KEY_CUSTOM_VOD_ITEMS].orEmpty()).toMutableList()
            current.removeAll { it.id == record.id }
            current.add(record)
            prefs[KEY_CUSTOM_VOD_ITEMS] = serializeCustomVod(current)
        }
    }

    suspend fun removeCustomVodItem(id: String) {
        context.heiderDataStore.edit { prefs ->
            val current = parseCustomVod(prefs[KEY_CUSTOM_VOD_ITEMS].orEmpty())
                .filterNot { it.id == id }
            prefs[KEY_CUSTOM_VOD_ITEMS] = serializeCustomVod(current)
        }
    }

    suspend fun savePlaylistUrls(urls: List<String>) {
        val clean = urls
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        context.heiderDataStore.edit { prefs ->
            if (clean.isEmpty()) {
                prefs.remove(KEY_PLAYLIST_URLS)
                prefs.remove(KEY_PLAYLIST_URL)
            } else {
                prefs[KEY_PLAYLIST_URLS] = clean.joinToString("\n")
                prefs[KEY_PLAYLIST_URL] = clean.first()
            }
        }
    }

    suspend fun clearPlaylistUrls() {
        context.heiderDataStore.edit { prefs ->
            prefs.remove(KEY_PLAYLIST_URLS)
            prefs.remove(KEY_PLAYLIST_URL)
        }
    }

    private fun parsePositions(raw: String): Map<String, Long> {
        val result = LinkedHashMap<String, Long>()
        raw.lineSequence().forEach { line ->
            val idx = line.lastIndexOf("||")
            if (idx > 0) {
                val url = line.substring(0, idx).trim()
                val pos = line.substring(idx + 2).trim().toLongOrNull()
                if (url.isNotBlank() && pos != null && pos > 0L) {
                    result[url] = pos
                }
            }
        }
        return result
    }

    private fun parseCustomVod(raw: String): List<CustomVodRecord> {
        val result = mutableListOf<CustomVodRecord>()
        raw.lineSequence().forEach { line ->
            val parts = line.split("||")
            if (parts.size >= 5) {
                val id = parts[0].trim()
                val category = parts[1].trim()
                val seriesName = parts[2].trim()
                val title = parts[3].trim()
                val url = parts[4].trim()
                if (id.isNotBlank() && title.isNotBlank() && url.isNotBlank()) {
                    result.add(CustomVodRecord(id, category, seriesName, title, url))
                }
            }
        }
        return result
    }

    private fun serializeCustomVod(items: List<CustomVodRecord>): String {
        return items.joinToString("\n") { item ->
            listOf(
                item.id.replace("||", ""),
                item.category.replace("||", ""),
                item.seriesName.replace("||", ""),
                item.title.replace("||", ""),
                item.streamUrl.replace("||", "")
            ).joinToString("||")
        }
    }
}
