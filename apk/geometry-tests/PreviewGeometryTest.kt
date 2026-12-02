package com.uzaktanbildirim.mobile

import kotlin.math.abs

private fun near(actual: Float, expected: Float) {
    check(abs(actual - expected) < 0.001f) { "$actual != $expected" }
}

fun main() {
    val fit = PreviewGeometry.fit(1000, 1000, 1920, 1080)!!
    near(fit.width, 1000f)
    near(fit.height, 562.5f)
    near(fit.top, 218.75f)
    check(PreviewGeometry.normalized(fit, 500f, 100f) == null)
    check(PreviewGeometry.normalized(fit, 500f, 500f) == (0.5 to 0.5))
    check(PreviewGeometry.normalized(fit, fit.right, fit.bottom) == (1.0 to 1.0))
    check(PreviewGeometry.fit(0, 10, 10, 10) == null)
    check(PreviewGeometry.fit(10, 10, -1, 10) == null)
    check(PreviewGeometry.normalized(fit, Float.NaN, 10f) == null)

    val geometry = PreviewGeometry.Content(1920, 1080, 1920, 1088)
    check(geometry.matches(1920, 1088))
    check(!geometry.matches(2560, 1440))
    check(!geometry.matches(1088, 1920))
    check(PreviewGeometry.content(1921, 1080, 1920, 1088) == null)
    check(PreviewGeometry.content(0, 1080, 1920, 1088) == null)
    val zoomed = PreviewGeometry.viewport(1000, 1000, 1920, 1080, 3f, .7f, .4f)!!
    val focus = PreviewGeometry.normalized(zoomed, 500f, 500f)!!
    near(focus.first.toFloat(), .7f)
    near(focus.second.toFloat(), .4f)
    val resized = PreviewGeometry.viewport(1200, 800, 2560, 1440, 3f,
        focus.first.toFloat(), focus.second.toFloat())!!
    val restored = PreviewGeometry.normalized(resized, 600f, 400f)!!
    near(restored.first.toFloat(), .7f)
    near(restored.second.toFloat(), .4f)
    val constrained = PreviewGeometry.viewport(1000, 1000, 1920, 1080, 1f, 0f, 1f)!!
    check(constrained == fit)

    val gate = PreviewFrameGate()
    val old = gate.submit()
    gate.reset()
    check(!gate.updated(old)) // Previous session cannot complete a new attach.
    check(!gate.updated(0)) // clearImage / no submitted frame.
    val fresh = gate.submit()
    check(!gate.updated(fresh + 1))
    check(gate.updated(fresh))
    check(!gate.updated(fresh)) // Exactly once per session.
    gate.reset()
    val dropped = gate.submit()
    val displayed = gate.submit()
    check(displayed > dropped)
    check(gate.updated(displayed)) // Dropped decoder frames need no callback.
    println("PASS: fit, inverse mapping, validation, crop matching, focus/scale restore, session presentation gate")
    rendererLifecycleTests()
    var zoom = PreviewGeometry.Transform(1f, 0f, 0f)
    repeat(8) {
        zoom = PreviewGeometry.zoomAt(zoom, 1.12f, 100f, -30f)
        check(kotlin.math.abs((100f - zoom.x) / zoom.scale - 100f) < 0.001f)
        check(kotlin.math.abs((-30f - zoom.y) / zoom.scale + 30f) < 0.001f)
    }
    check(zoom.scale > 2f)
    check(PreviewGeometry.zoomAt(zoom, Float.NaN, 0f, 0f) == zoom)
    println("PASS: stationary viewport pinch keeps the finger anchor over repeated scale events")
    zoomViewTests()
    check(PreviewGeometry.zoomAt(PreviewGeometry.Transform(1f, 0f, 0f), 30f, 0f, 0f).scale == 10f)
    val resume = PreviewResumeState()
    resume.background(true, true)
    resume.background(false, false) // A second pause after teardown must not erase intent.
    check(resume.screen && resume.camera)
    resume.stopScreen()
    check(!resume.screen && resume.camera)
    resume.clear()
    check(!resume.screen && !resume.camera)
    println("PASS: 10x zoom limit and preview intent across repeated background transitions")
    val fpsMeter = PreviewFpsMeter()
    check(fpsMeter.frame(1L) == null)
    for (i in 1..9) check(fpsMeter.frame(1L + i * 100_000_000L) == null)
    check(fpsMeter.frame(1_000_000_001L) == 10.0)
    fpsMeter.reset()
    check(fpsMeter.frame(9_000_000_001L) == null)
    println("PASS: actual displayed FPS interval and session reset")
}
