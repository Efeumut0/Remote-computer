package com.uzaktanbildirim.mobile

import org.json.JSONArray
import org.json.JSONObject

/**
 * "PC acildi" bildiriminde gorunecek ozel butonlarin (makro) veri modeli.
 *
 * Her buton bir [NotificationMacro], birden fazla [NotificationMacroStep] iceren siralı bir senaryodur.
 * Her adim tek bir PC komutu (`commandType` + `payload`) calistirir ve ardindan [delayAfterMs] kadar bekler.
 */
data class NotificationMacroStep(
    val commandType: String,
    val payloadJson: String,
    val displayName: String,
    val delayAfterMs: Long,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("commandType", commandType)
        .put("payloadJson", payloadJson)
        .put("displayName", displayName)
        .put("delayAfterMs", delayAfterMs)

    fun payloadObject(): JSONObject = runCatching { JSONObject(payloadJson) }.getOrElse { JSONObject() }

    companion object {
        fun fromJson(json: JSONObject): NotificationMacroStep = NotificationMacroStep(
            commandType = json.optString("commandType", "").trim(),
            payloadJson = json.optString("payloadJson", "{}").ifBlank { "{}" },
            displayName = json.optString("displayName", "").trim(),
            delayAfterMs = json.optLong("delayAfterMs", 0L).coerceIn(0L, MAX_STEP_DELAY_MS),
        )

        const val MAX_STEP_DELAY_MS = 300_000L
    }
}

data class NotificationMacro(
    val label: String,
    val steps: List<NotificationMacroStep>,
) {
    val isUsable: Boolean
        get() = label.isNotBlank() && steps.any { it.commandType.isNotBlank() }

    fun toJson(): JSONObject {
        val stepsArray = JSONArray()
        steps.forEach { stepsArray.put(it.toJson()) }
        return JSONObject()
            .put("label", label)
            .put("steps", stepsArray)
    }

    companion object {
        fun fromJson(json: JSONObject): NotificationMacro {
            val stepsArray = json.optJSONArray("steps") ?: JSONArray()
            val steps = buildList {
                for (index in 0 until stepsArray.length()) {
                    val stepJson = stepsArray.optJSONObject(index) ?: continue
                    add(NotificationMacroStep.fromJson(stepJson))
                }
            }
            return NotificationMacro(label = json.optString("label", "").trim(), steps = steps)
        }
    }
}

/**
 * Uc buton slotunu [DeviceStore] icinde JSON olarak tutar. Liste her zaman [SLOT_COUNT] uzunlugundadir;
 * bos slot `null` ile temsil edilir.
 */
object NotificationMacroStore {
    const val SLOT_COUNT = 3

    fun load(store: DeviceStore): List<NotificationMacro?> {
        val result = arrayOfNulls<NotificationMacro>(SLOT_COUNT)
        runCatching {
            val array = JSONArray(store.notificationMacrosJson)
            for (index in 0 until minOf(array.length(), SLOT_COUNT)) {
                val slot = array.opt(index)
                if (slot is JSONObject) {
                    val macro = NotificationMacro.fromJson(slot)
                    result[index] = if (macro.isUsable) macro else null
                }
            }
        }
        return result.toList()
    }

    fun save(store: DeviceStore, macros: List<NotificationMacro?>) {
        val array = JSONArray()
        for (index in 0 until SLOT_COUNT) {
            val macro = macros.getOrNull(index)
            if (macro != null && macro.isUsable) {
                array.put(macro.toJson())
            } else {
                array.put(JSONObject.NULL)
            }
        }
        store.notificationMacrosJson = array.toString()
    }
}
