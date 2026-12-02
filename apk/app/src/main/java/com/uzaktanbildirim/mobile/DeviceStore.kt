package com.uzaktanbildirim.mobile

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class P2pFeature(val key: String) {
    ScreenLive("screen_live"),
    CameraLive("camera_live"),
    PcAudio("pc_audio"),
    MicrophoneAudio("microphone_audio"),
    RemoteControl("remote_control"),
    FileTransfer("file_transfer"),
    SystemMonitor("system_monitor"),
    ProcessIcons("process_icons"),
    PhoneMicToPc("phone_mic_to_pc"),
}

class DeviceStore(context: Context) {
    private val preferences = context.getSharedPreferences("remote-control-store", Context.MODE_PRIVATE)

    private fun normalizedPcScope(pcId: String?): String = pcId?.trim().takeIf { !it.isNullOrEmpty() } ?: "unpaired"

    private fun pcScopedKey(baseKey: String, pcId: String?): String = "pc:${normalizedPcScope(pcId)}:$baseKey"

    fun migrateLegacyPcScopedStateIfNeeded(pcId: String?) {
        val scopedPcId = pcId?.trim().takeIf { !it.isNullOrEmpty() } ?: return
        if (preferences.getBoolean("pc_scoped_settings_migrated", false)) {
            return
        }

        val editor = preferences.edit()
        if (preferences.contains("clipboard_sync_enabled")) {
            editor.putBoolean(
                pcScopedKey("clipboard_sync_enabled", scopedPcId),
                preferences.getBoolean("clipboard_sync_enabled", false),
            )
        }
        if (preferences.contains("live_preview_enabled")) {
            editor.putBoolean(
                pcScopedKey("live_preview_enabled", scopedPcId),
                preferences.getBoolean("live_preview_enabled", false),
            )
        }
        if (preferences.contains("shortcut_items_json")) {
            editor.putString(
                pcScopedKey("shortcut_items_json", scopedPcId),
                preferences.getString("shortcut_items_json", "[]") ?: "[]",
            )
        }
        if (preferences.contains("remote_path")) {
            editor.putString(
                pcScopedKey("remote_path", scopedPcId),
                preferences.getString("remote_path", "") ?: "",
            )
        }
        editor.putBoolean("pc_scoped_settings_migrated", true).apply()
    }

    var workerUrl: String
        get() = preferences.getString("worker_url", "") ?: ""
        set(value) = preferences.edit().putString("worker_url", value.trim()).apply()

    var ownerToken: String
        get() = preferences.getString("owner_token", "") ?: ""
        set(value) = preferences.edit().putString("owner_token", value).apply()

    var pairedPcId: String
        get() = preferences.getString("paired_pc_id", "") ?: ""
        set(value) = preferences.edit().putString("paired_pc_id", value).apply()

    var pairedPcName: String
        get() = preferences.getString("paired_pc_name", "") ?: ""
        set(value) = preferences.edit().putString("paired_pc_name", value).apply()

    var deviceName: String
        get() = preferences.getString("device_name", android.os.Build.MODEL ?: "Android") ?: "Android"
        set(value) = preferences.edit().putString("device_name", value).apply()

    var fcmToken: String
        get() = preferences.getString("fcm_token", "") ?: ""
        set(value) = preferences.edit().putString("fcm_token", value).apply()

    fun getRemotePath(pcId: String?): String {
        migrateLegacyPcScopedStateIfNeeded(pcId)
        return preferences.getString(pcScopedKey("remote_path", pcId), "") ?: ""
    }

    fun setRemotePath(pcId: String?, value: String) {
        preferences.edit().putString(pcScopedKey("remote_path", pcId), value.trim()).apply()
    }

    fun getClipboardSyncEnabled(pcId: String?): Boolean {
        migrateLegacyPcScopedStateIfNeeded(pcId)
        return preferences.getBoolean(pcScopedKey("clipboard_sync_enabled", pcId), false)
    }

    fun setClipboardSyncEnabled(pcId: String?, value: Boolean) {
        preferences.edit().putBoolean(pcScopedKey("clipboard_sync_enabled", pcId), value).apply()
    }

    fun getEnabledClipboardSyncPcIds(): Set<String> {
        return preferences.all.entries
            .asSequence()
            .filter { (key, value) -> key.startsWith("pc:") && key.endsWith(":clipboard_sync_enabled") && value == true }
            .map { (key, _) -> key.removePrefix("pc:").removeSuffix(":clipboard_sync_enabled") }
            .filter { it.isNotBlank() && it != "unpaired" }
            .toSet()
    }

    fun getLivePreviewEnabled(pcId: String?): Boolean {
        migrateLegacyPcScopedStateIfNeeded(pcId)
        return preferences.getBoolean(pcScopedKey("live_preview_enabled", pcId), false)
    }

    fun setLivePreviewEnabled(pcId: String?, value: Boolean) {
        preferences.edit().putBoolean(pcScopedKey("live_preview_enabled", pcId), value).apply()
    }

    fun getLivePreviewMode(pcId: String?): String {
        migrateLegacyPcScopedStateIfNeeded(pcId)
        return preferences.getString(pcScopedKey("live_preview_mode", pcId), "original") ?: "original"
    }

    fun setLivePreviewMode(pcId: String?, value: String) {
        preferences.edit().putString(pcScopedKey("live_preview_mode", pcId), value.trim()).apply()
    }

    fun getCameraPreviewEnabled(pcId: String?): Boolean {
        migrateLegacyPcScopedStateIfNeeded(pcId)
        return preferences.getBoolean(pcScopedKey("camera_preview_enabled", pcId), false)
    }

    fun setCameraPreviewEnabled(pcId: String?, value: Boolean) {
        preferences.edit().putBoolean(pcScopedKey("camera_preview_enabled", pcId), value).apply()
    }

    fun getCameraQualityMode(pcId: String?): String {
        migrateLegacyPcScopedStateIfNeeded(pcId)
        return preferences.getString(pcScopedKey("camera_quality_mode", pcId), "hd_720") ?: "hd_720"
    }

    fun setCameraQualityMode(pcId: String?, value: String) {
        preferences.edit().putString(pcScopedKey("camera_quality_mode", pcId), value.trim()).apply()
    }

    fun getCameraLiveMode(pcId: String?): String {
        migrateLegacyPcScopedStateIfNeeded(pcId)
        return preferences.getString(pcScopedKey("camera_live_mode", pcId), "session") ?: "session"
    }

    fun setCameraLiveMode(pcId: String?, value: String) {
        preferences.edit().putString(pcScopedKey("camera_live_mode", pcId), value.trim()).apply()
    }

    fun getSelectedCameraId(pcId: String?): String {
        migrateLegacyPcScopedStateIfNeeded(pcId)
        return preferences.getString(pcScopedKey("selected_camera_id", pcId), "") ?: ""
    }

    fun setSelectedCameraId(pcId: String?, value: String) {
        preferences.edit().putString(pcScopedKey("selected_camera_id", pcId), value.trim()).apply()
    }

    fun getCameraMirrorEnabled(pcId: String?): Boolean {
        migrateLegacyPcScopedStateIfNeeded(pcId)
        return preferences.getBoolean(pcScopedKey("camera_mirror_enabled", pcId), false)
    }

    fun setCameraMirrorEnabled(pcId: String?, value: Boolean) {
        preferences.edit().putBoolean(pcScopedKey("camera_mirror_enabled", pcId), value).apply()
    }

    var backgroundPermissionGranted: Boolean
        get() = preferences.getBoolean("background_permission_granted", false)
        set(value) = preferences.edit().putBoolean("background_permission_granted", value).apply()

    var backgroundPermissionLastCheckedAt: Long
        get() = preferences.getLong("background_permission_last_checked_at", 0L)
        set(value) = preferences.edit().putLong("background_permission_last_checked_at", value).apply()

    var backgroundClipboardMonitoringEnabled: Boolean
        get() = preferences.getBoolean("background_clipboard_monitoring_enabled", false)
        set(value) = preferences.edit().putBoolean("background_clipboard_monitoring_enabled", value).apply()

    var autoStartServiceEnabled: Boolean
        get() = preferences.getBoolean("auto_start_service_enabled", false)
        set(value) = preferences.edit().putBoolean("auto_start_service_enabled", value).apply()

    var lastLocalClipboardSignature: String
        get() = preferences.getString("last_local_clipboard_signature", "") ?: ""
        set(value) = preferences.edit().putString("last_local_clipboard_signature", value).apply()

    var workerR2SupportState: Int
        get() = preferences.getInt("worker_r2_support_state", -1)
        set(value) = preferences.edit().putInt("worker_r2_support_state", value).apply()

    var hasSeenFirstRunPrompt: Boolean
        get() = preferences.getBoolean("has_seen_first_run_prompt", false)
        set(value) = preferences.edit().putBoolean("has_seen_first_run_prompt", value).apply()

    var p2pEnabled: Boolean
        get() = preferences.getBoolean("p2p_enabled", false)
        set(value) = preferences.edit().putBoolean("p2p_enabled", value).apply()

    fun getP2pFeatureEnabled(feature: P2pFeature): Boolean {
        return preferences.getBoolean("p2p_feature_${feature.key}", false)
    }

    fun setP2pFeatureEnabled(feature: P2pFeature, enabled: Boolean) {
        preferences.edit().putBoolean("p2p_feature_${feature.key}", enabled).apply()
    }

    fun effectiveP2p(feature: P2pFeature): Boolean = p2pEnabled && getP2pFeatureEnabled(feature)

    var p2pVideoTransportMode: String
        get() = preferences.getString("p2p_video_transport_mode", "data_channel_jpeg") ?: "data_channel_jpeg"
        set(value) = preferences.edit().putString("p2p_video_transport_mode", value.trim()).apply()

    var p2pScreenQualityMode: String
        get() = preferences.getString("p2p_screen_quality_mode", "original_30") ?: "original_30"
        set(value) = preferences.edit().putString("p2p_screen_quality_mode", value.trim()).apply()

    var p2pScreenFps: Int
        get() = preferences.getInt("p2p_screen_fps", 30)
        set(value) = preferences.edit().putInt("p2p_screen_fps", value).apply()

    var p2pCameraQualityMode: String
        get() = preferences.getString("p2p_camera_quality_mode", "hd_720") ?: "hd_720"
        set(value) = preferences.edit().putString("p2p_camera_quality_mode", value.trim()).apply()

    var p2pCameraFps: Int
        get() = preferences.getInt("p2p_camera_fps", 30)
        set(value) = preferences.edit().putInt("p2p_camera_fps", value).apply()

    var selectedWindowsAudioOutputId: String
        get() = preferences.getString("selected_windows_audio_output_id", "") ?: ""
        set(value) = preferences.edit().putString("selected_windows_audio_output_id", value).apply()

    var selectedPhoneMicOutputId: String
        get() = preferences.getString("selected_phone_mic_output_id", "") ?: ""
        set(value) = preferences.edit().putString("selected_phone_mic_output_id", value).apply()

    var selectedP2pMicrophoneDeviceNumber: Int
        get() = preferences.getInt("selected_p2p_microphone_device_number", -1)
        set(value) = preferences.edit().putInt("selected_p2p_microphone_device_number", value).apply()

    var agentHiddenModeDesired: Boolean
        get() = preferences.getBoolean("agent_hidden_mode_desired", false)
        set(value) = preferences.edit().putBoolean("agent_hidden_mode_desired", value).apply()

    fun getLastRemoteClipboardEventAt(pcId: String?): Long {
        return preferences.getLong(pcScopedKey("last_remote_clipboard_event_at", pcId), 0L)
    }

    fun setLastRemoteClipboardEventAt(pcId: String?, value: Long) {
        preferences.edit().putLong(pcScopedKey("last_remote_clipboard_event_at", pcId), value).apply()
    }

    fun getClipboardLastSentAt(pcId: String?): Long {
        return preferences.getLong(pcScopedKey("clipboard_last_sent_at", pcId), 0L)
    }

    fun setClipboardLastSentAt(pcId: String?, value: Long) {
        preferences.edit().putLong(pcScopedKey("clipboard_last_sent_at", pcId), value).apply()
    }

    fun getClipboardLastReceivedAt(pcId: String?): Long {
        return preferences.getLong(pcScopedKey("clipboard_last_received_at", pcId), 0L)
    }

    fun setClipboardLastReceivedAt(pcId: String?, value: Long) {
        preferences.edit().putLong(pcScopedKey("clipboard_last_received_at", pcId), value).apply()
    }

    fun getClipboardLastErrorAt(pcId: String?): Long {
        return preferences.getLong(pcScopedKey("clipboard_last_error_at", pcId), 0L)
    }

    fun setClipboardLastErrorAt(pcId: String?, value: Long) {
        preferences.edit().putLong(pcScopedKey("clipboard_last_error_at", pcId), value).apply()
    }

    var notificationDisplayLimit: Int
        get() = preferences.getInt("notification_display_limit", 5).coerceIn(5, 50)
        set(value) = preferences.edit().putInt("notification_display_limit", value.coerceIn(5, 50)).apply()

    var notificationMacrosJson: String
        get() = preferences.getString("notification_macros_json", "[]") ?: "[]"
        set(value) = preferences.edit().putString("notification_macros_json", value).apply()

    fun getShortcutItemsJson(pcId: String?): String {
        migrateLegacyPcScopedStateIfNeeded(pcId)
        return preferences.getString(pcScopedKey("shortcut_items_json", pcId), "[]") ?: "[]"
    }

    fun setShortcutItemsJson(pcId: String?, value: String) {
        preferences.edit().putString(pcScopedKey("shortcut_items_json", pcId), value).apply()
    }

    fun putDurableCommandPayload(localId: String, payloadJson: String) {
        preferences.edit()
            .putString(durablePayloadKey(localId), payloadJson)
            .apply()
    }

    fun getDurableCommandPayload(localId: String): String {
        return preferences.getString(durablePayloadKey(localId), "{}") ?: "{}"
    }

    fun removeDurableCommandPayload(localId: String) {
        preferences.edit().remove(durablePayloadKey(localId)).apply()
    }

    fun putDurableCommandResult(localId: String, result: JSONObject) {
        val existingIds = readDurableResultIds().filterNot { it == localId }.toMutableList()
        existingIds += localId

        val overflow = (existingIds.size - MAX_DURABLE_RESULTS).coerceAtLeast(0)
        val idsToRemove = existingIds.take(overflow)
        val retainedIds = existingIds.drop(overflow)

        val editor = preferences.edit()
            .putString(durableResultKey(localId), result.toString())
            .putString(DURABLE_RESULT_IDS_KEY, JSONArray(retainedIds).toString())

        idsToRemove.forEach { id ->
            editor.remove(durableResultKey(id))
            editor.remove(durablePayloadKey(id))
        }

        editor.apply()
    }

    fun consumeDurableCommandResult(localId: String): JSONObject? {
        val text = preferences.getString(durableResultKey(localId), null) ?: return null
        val ids = readDurableResultIds().filterNot { it == localId }
        preferences.edit()
            .remove(durableResultKey(localId))
            .putString(DURABLE_RESULT_IDS_KEY, JSONArray(ids).toString())
            .apply()

        return runCatching { JSONObject(text) }.getOrNull()
    }

    fun consumeRecentDurableCommandResults(): List<JSONObject> {
        val ids = readDurableResultIds()
        if (ids.isEmpty()) {
            return emptyList()
        }

        val results = ids.mapNotNull { id ->
            preferences.getString(durableResultKey(id), null)
                ?.let { text -> runCatching { JSONObject(text) }.getOrNull() }
        }

        val editor = preferences.edit().remove(DURABLE_RESULT_IDS_KEY)
        ids.forEach { id -> editor.remove(durableResultKey(id)) }
        editor.apply()
        return results
    }

    fun markIncomingClipboardText(pcId: String?, text: String) {
        preferences.edit()
            .putString(pcScopedKey("incoming_clipboard_text", pcId), text)
            .putLong(pcScopedKey("incoming_clipboard_at", pcId), System.currentTimeMillis())
            .apply()
    }

    fun shouldSuppressClipboardEcho(pcId: String?, text: String, windowMs: Long = 8_000L): Boolean {
        val incomingText = preferences.getString(pcScopedKey("incoming_clipboard_text", pcId), null) ?: return false
        val incomingAt = preferences.getLong(pcScopedKey("incoming_clipboard_at", pcId), 0L)
        if (System.currentTimeMillis() - incomingAt > windowMs) {
            return false
        }

        return incomingText == text
    }

    fun clearIncomingClipboardMarker(pcId: String?) {
        preferences.edit()
            .remove(pcScopedKey("incoming_clipboard_text", pcId))
            .remove(pcScopedKey("incoming_clipboard_at", pcId))
            .apply()
    }

    private fun durablePayloadKey(localId: String): String = "durable_command_payload:$localId"

    private fun durableResultKey(localId: String): String = "durable_command_result:$localId"

    private fun readDurableResultIds(): List<String> {
        val text = preferences.getString(DURABLE_RESULT_IDS_KEY, "[]") ?: "[]"
        val array = runCatching { JSONArray(text) }.getOrElse { JSONArray() }
        return buildList {
            for (index in 0 until array.length()) {
                val id = array.optString(index).trim()
                if (id.isNotBlank()) {
                    add(id)
                }
            }
        }
    }

    companion object {
        // Keep shortcuts scoped to the selected PC; identical paths on another PC may differ.
        private const val DURABLE_RESULT_IDS_KEY = "durable_command_result_ids"
        private const val MAX_DURABLE_RESULTS = 25
    }

    fun getFileFavorites(pcId: String?): List<Pair<String, String>> {
        val items = runCatching { JSONArray(preferences.getString(pcScopedKey("file_favorites", pcId), "[]")) }.getOrElse { JSONArray() }
        return (0 until items.length()).mapNotNull { index ->
            val item = items.optJSONObject(index) ?: return@mapNotNull null
            val path = item.optString("path").trim()
            if (path.isBlank()) null else item.optString("name").ifBlank { path } to path
        }
    }

    fun setFileFavorites(pcId: String?, items: List<Pair<String, String>>) {
        val array = JSONArray()
        items.distinctBy { it.second.lowercase(java.util.Locale.ROOT) }.take(30).forEach { (name, path) ->
            array.put(JSONObject().put("name", name.take(80)).put("path", path))
        }
        preferences.edit().putString(pcScopedKey("file_favorites", pcId), array.toString()).apply()
    }
}
