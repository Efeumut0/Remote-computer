package com.uzaktanbildirim.mobile

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import java.io.PrintWriter
import java.io.StringWriter

/** No androidx/JUnit dependency. This runner is explicitly selected by adb am instrument. */
class PreviewRecorderInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        super.onStart()
        val results = Bundle()
        try {
            sendStatus(0, Bundle().apply { putString("stream", "\nRunning preview recorder codec checks...\n") })
            val report = PreviewVideoRecorderDeviceCheck.run(targetContext)
            results.putString("stream", "\n$report\nOK (odd size + 1440p, real device codec)\n")
            results.putString("preview_recorder_result", "PASS")
            finish(Activity.RESULT_OK, results)
        } catch (error: Throwable) {
            val stack = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
            results.putString("stream", "\nFAIL preview recorder codec checks\n$stack\n")
            results.putString("shortMsg", error.toString())
            results.putString("longMsg", stack)
            results.putString("preview_recorder_result", "FAIL")
            finish(Activity.RESULT_CANCELED, results)
        }
    }
}
