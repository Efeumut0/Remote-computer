package com.uzaktanbildirim.mobile

import android.text.Spanned
import androidx.core.text.HtmlCompat

object GettingStartedGuide {
    fun buildGuideText(): Spanned = HtmlCompat.fromHtml(
        if (BuildConfig.FORCE_ENGLISH) english else turkish,
        HtmlCompat.FROM_HTML_MODE_LEGACY,
    )

    private val turkish = """
        <b>Uzaktan Bildirim kurulum rehberi</b><br/><br/>
        1. ZIP'i tamamen cikarin. Ayrintili adimlar ana klasordeki surum notlarinda yer alir.<br/>
        2. Cloudflare Worker'i kendi hesabinizda kurun. D1 zorunlu, R2 istege baglidir. Bildirimler icin Worker'i APK ile ayni Firebase projesine baglayin.<br/>
        3. Windows'ta .NET 10 Desktop Runtime (x64) kurulu olmali. <tt>exe</tt> klasorunu butun olarak saklayin. <tt>PcRemoteAgent.exe</tt> dosyasini acin ve kendi Worker adresinizle baglanin.<br/>
        4. Android uygulamasini kendiniz derliyorsaniz <tt>google-services.json</tt> dosyanizi <tt>apk/app</tt> icine koyun. PowerShell'de <tt>apk/build-android.ps1</tt> betigini kullanin.<br/>
        5. Android'e ayni Worker adresini girin ve Windows ajaninin gosterdiği eslesme koduyla baglanin.
    """.trimIndent()

    private val english = """
        <b>Remote Notification setup</b><br/><br/>
        1. Extract the full ZIP. See the release notes at its root for the setup commands.<br/>
        2. Deploy the Worker to your own Cloudflare account. D1 is required and R2 is optional. For push notifications, configure the Worker to send through the Firebase project used to build the APK.<br/>
        3. Install .NET 10 Desktop Runtime (x64). Keep the entire <tt>exe</tt> folder together. Run <tt>PcRemoteAgent.exe</tt> and connect to your own Worker URL.<br/>
        4. To build the Android app, place your Android <tt>google-services.json</tt> under <tt>apk/app</tt>. Run <tt>apk/build-android.ps1</tt> from PowerShell.<br/>
        5. Use the same Worker URL on Android and enter the pairing code displayed in the Windows agent.
    """.trimIndent()
}
