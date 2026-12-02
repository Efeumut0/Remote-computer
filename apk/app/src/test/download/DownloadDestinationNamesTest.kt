package com.uzaktanbildirim.mobile

/** Dependency-free executable regression tests; compile alongside DownloadDestination.kt. */
fun main() {
    check(DownloadDestinationNames.sanitize("../../camera/frame.png") == "frame.png")
    check(DownloadDestinationNames.sanitize("C:\\temp\\clip.mp4") == "clip.mp4")
    check(DownloadDestinationNames.sanitize("../\u0000bad:name?.zip") == "_bad_name_.zip")
    check(DownloadDestinationNames.sanitize("..") == "download")
    check(DownloadDestinationNames.sanitize("   ") == "download")
    check(DownloadDestinationNames.unique("clip.mp4", setOf("clip.mp4", "clip (1).mp4")) == "clip (2).mp4")
    check(DownloadDestinationNames.unique("photo.PNG", setOf("PHOTO.png")) == "photo (1).PNG")
    check(DownloadDestinationNames.unique("archive.tar.gz", setOf("archive.tar.gz")) == "archive.tar (1).gz")
    check(DownloadDestinationNames.unique("README", setOf("README")) == "README (1)")
    check(DownloadDestinationNames.unique(".hidden", setOf(".hidden")) == ".hidden (1)")
    val crowded = (0..9999).map { if (it == 0) "clip.mp4" else "clip ($it).mp4" }.toSet()
    check(runCatching { DownloadDestinationNames.unique("clip.mp4", crowded) }.exceptionOrNull() is java.io.IOException)
    println("Download destination filename tests passed (11 checks).")
}
