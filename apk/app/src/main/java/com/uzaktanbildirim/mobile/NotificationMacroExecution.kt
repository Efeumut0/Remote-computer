package com.uzaktanbildirim.mobile

internal data class NotificationMacroProgress(
    val nextStep: Int = 0,
    val readyAtMs: Long = 0,
    val failed: Boolean = false,
)

internal class NotificationMacroFailed : Exception("Makro adimi basarisiz; sonraki adimlar durduruldu.")

/** Checkpoint only after confirmed success. An interrupted await always reuses the same remote ID. */
internal object NotificationMacroExecution {
    suspend fun run(
        workId: String,
        delays: List<Long>,
        load: () -> NotificationMacroProgress,
        save: (NotificationMacroProgress) -> Unit,
        now: () -> Long,
        wait: suspend (Long) -> Unit,
        await: suspend (Int, String) -> Boolean,
    ) {
        var progress = load()
        if (progress.failed) throw NotificationMacroFailed()
        require(progress.nextStep in 0..delays.size) { "Gecersiz makro ilerlemesi" }
        for (index in progress.nextStep until delays.size) {
            val remaining = progress.readyAtMs - now()
            if (remaining > 0) wait(remaining)
            if (!await(index, "macro-$workId-step-$index")) {
                save(progress.copy(failed = true))
                throw NotificationMacroFailed()
            }
            progress = NotificationMacroProgress(index + 1,
                if (index < delays.lastIndex) now() + delays[index].coerceIn(0, 300_000) else 0)
            save(progress)
        }
    }
}

internal object NotificationActionLayout {
    fun slots(usableSlots: List<Int>): List<Int> = if (needsMore(usableSlots)) usableSlots.take(1) else usableSlots
    fun needsMore(usableSlots: List<Int>): Boolean = usableSlots.size > 2
}
