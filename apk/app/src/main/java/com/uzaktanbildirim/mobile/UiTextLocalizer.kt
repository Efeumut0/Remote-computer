package com.uzaktanbildirim.mobile

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.TextView
import java.util.Collections
import java.util.WeakHashMap

object UiTextLocalizer {
    private const val MIN_TRANSLATION_INTERVAL_MS = 120L

    private val installedRoots = Collections.newSetFromMap(WeakHashMap<View, Boolean>())

    private val exactMap = linkedMapOf(
        "Uzaktan Kontrol" to "Remote Control",
        "Uzaktan Bildirim" to "Remote Notification",
        "Bildirim, dosya ve sistem kontrolu." to "Notifications, files, and system control.",
        "Ana Panel" to "Home",
        "Kisayollar" to "Shortcuts",
        "Dosyalar" to "Files",
        "Sistem" to "System",
        "Bildirimler" to "Notifications",
        "Ayarlar" to "Settings",
        "Log" to "Log",
        "Logu kopyala" to "Copy log",
        "Kisayol paneli" to "Shortcut panel",
        "Sirala" to "Reorder",
        "Henuz kısayol eklenmedi. Son karttaki arti ile yeni bir tane ekleyebilirsin." to "No shortcuts yet. Use the plus tile to add one.",
        "EXE, kisayol, klasor, URL, CMD, PowerShell ve Calistir komutlari ekleyebilirsin. Uzun basarak duzenle veya sil." to "You can add EXE, shortcut, folder, URL, CMD, PowerShell, and Run commands. Long press to edit or delete.",
        "Kartlara dokununca secili PC uzerinde calisir. Linkler varsayilan tarayicida, protokol linkleri destekleyen uygulamada acilir." to "Tap a tile to run it on the selected PC. Links open in the default browser or a matching protocol app.",
        "Worker URL" to "Worker URL",
        "Telefon adi" to "Phone name",
        "Ayarlarimi kaydet" to "Save settings",
        "Worker dosya modu: Kontrol ediliyor." to "Worker file mode: Checking.",
        "P2P canlı bağlantı kullan" to "Use P2P live connection",
        "P2P kapalı. Alt özellikler eski Worker/R2 yolunu kullanır." to "P2P is off. Child features use the existing Worker/R2 path.",
        "P2P acik. Secilen ozellikler once P2P dener, uygun olanlarda otomatik fallback yapar." to "P2P is on. Selected features try P2P first and fall back where supported.",
        "Ekran canlı izlemede P2P kullan" to "Use P2P for live screen view",
        "Kamera canlı izlemede P2P kullan" to "Use P2P for live camera view",
        "Uzaktan kontrolde P2P input kullan" to "Use P2P input for remote control",
        "PC sesini P2P ile dinle" to "Listen to PC audio over P2P",
        "Mikrofonu P2P ile dinle" to "Listen to microphone over P2P",
        "Büyük dosya transferinde P2P dene (deneysel)" to "Try P2P for large file transfers (experimental)",
        "Canlı sistem izlemeyi P2P ile kullan" to "Use P2P for live system monitoring",
        "Process ikonlarını P2P ile yükle" to "Load process icons over P2P",
        "Telefon mikrofonunu PC hoparlorunden cal (deneysel)" to "Play phone microphone through PC speakers (experimental)",
        "P2P goruntu tasima modu" to "P2P video transport mode",
        "Dinlenecek PC mikrofonu" to "PC microphone to listen to",
        "Telefon mikrofonu PC cikisi" to "Phone microphone PC output",
        "P2P ekran kalitesi" to "P2P screen quality",
        "P2P ekran FPS" to "P2P screen FPS",
        "P2P kamera kalitesi" to "P2P camera quality",
        "P2P kamera FPS" to "P2P camera FPS",
        "PC sesini dinle" to "Listen to PC audio",
        "Mikrofonu dinle" to "Listen to microphone",
        "P2P sesi durdur" to "Stop P2P audio",
        "Telefon mikrofonunu PC'de cal" to "Play phone microphone on PC",
        "Telefon mikrofonunu durdur" to "Stop phone microphone",
        "P2P sistem özellikleri ana ayara bağlı." to "P2P system features depend on the main P2P setting.",
        "Arka plan calisma izni" to "Background activity permission",
        "Arka plan izni durumu kontrol ediliyor." to "Checking background permission status.",
        "Izni iste" to "Request permission",
        "Durumu kontrol et" to "Check status",
        "Ek ayarlari ac" to "Open extra settings",
        "Arka plan pano takibi (Deneysel)" to "Background clipboard monitoring (experimental)",
        "Ikonlari yenile" to "Refresh icons",
        "Log kopyalandi." to "Log copied.",
        "Kopyalanacak log yok." to "No log to copy.",
        "Once process listesini yukle." to "Load the process list first.",
        "Process ikonlari yenilenemedi: process listesi bos." to "Process icons could not be refreshed: the process list is empty.",
        "Temiz kurulumda Worker URL ve secili PC APK'nin icine gomulmez. Baglanti bilgilerini sonradan sen girersin." to "In a clean setup, the Worker URL and selected PC are not embedded into the APK. You enter the connection details later.",
        "PC ajanini gorunmez calistir" to "Run the PC agent invisibly",
        "Gorunmez mod durumu bilinmiyor." to "Invisible mode status is unknown.",
        "Gorunmez mod durumu PC'den okunacak." to "Invisible mode status will be read from the PC.",
        "Gorunmez mod icin once bir PC sec." to "Select a PC before using invisible mode.",
        "PC ajani gorunmez modda calisiyor." to "The PC agent is running in invisible mode.",
        "PC ajani normal/tray modunda." to "The PC agent is in normal/tray mode.",
        "PC ajanina gorunmez mod komutu gonderiliyor..." to "Sending invisible mode command to the PC agent...",
        "PC ajanina gorunmez modu kapatma komutu gonderiliyor..." to "Sending disable invisible mode command to the PC agent...",
        "PC ajani gorunmez moda alindi." to "The PC agent was moved to invisible mode.",
        "PC ajani gorunmez moddan cikarildi." to "The PC agent was restored from invisible mode.",
        "Eslestirme kodu" to "Pairing code",
        "PC ile eslestir" to "Pair with PC",
        "PC durumunu yenile" to "Refresh PC status",
        "Secili PC: -" to "Selected PC: -",
        "Bilinmiyor" to "Unknown",
        "Eslemeyi kaldir" to "Remove pairing",
        "Secili Worker: R2 destegi kontrol ediliyor." to "Selected Worker: checking R2 support.",
        "Coklu PC secimi" to "Multi-PC selection",
        "Durum burada gorunecek." to "Status will appear here.",
        "Hesaptaki PC'ler burada ozetlenecek." to "PCs in the account will be summarized here.",
        "Bildirim ayarlari" to "Notification settings",
        "Bildirim tercihleri burada gorunecek." to "Notification preferences will appear here.",
        "Bildirim tercihlerini buradan yonetebilirsin." to "You can manage notification preferences here.",
        "Ayarlari yukle" to "Load settings",
        "Ayarlari kaydet" to "Save settings",
        "PC acilinca bildir" to "Notify when PC starts",
        "PC kapaninca bildir" to "Notify when PC shuts down",
        "Ajan kapaninca bildir" to "Notify when agent closes",
        "Uyku modunu bildir" to "Notify on sleep",
        "Uyandiginda bildir" to "Notify on wake",
        "Baglanti kesildiginde bildir" to "Notify on disconnect",
        "Basarisiz komutlari bildir" to "Notify on failed commands",
        "Bildirim listesi limiti" to "Notification list limit",
        "Bildirim merkezinde ayni anda kac bildirim gosterilecegini belirler. 5 ile 50 arasi bir deger kullan." to "Sets how many notifications are shown in the notification center at once. Use a value from 5 to 50.",
        "Guvenlik ve oturum" to "Security and session",
        "Kilitle" to "Lock",
        "Zorla kapat" to "Force shutdown",
        "Zorla yeniden baslat" to "Force restart",
        "Oturumu kapat" to "Log off",
        "Medya ve ses" to "Media and sound",
        "Sonraki" to "Next",
        "Onceki" to "Previous",
        "Windows ses cikisi" to "Windows audio output",
        "Ses: -" to "Volume: -",
        "Cikis cihazi yok" to "No output device",
        "Mikrofon bulunamadi" to "No microphone found",
        "Ses +" to "Volume +",
        "Ses -" to "Volume -",
        "Mute / Sessize al" to "Mute / Unmute",
        "Uygulama baslat" to "Launch app",
        "Chrome + Spotify + Discord ac" to "Open Chrome + Spotify + Discord",
        "Custom uygulama yolu veya alias" to "Custom app path or alias",
        "Custom uygulama argumanlari (opsiyonel)" to "Custom app arguments (optional)",
        "Secili custom uygulamayi calistir" to "Run selected custom app",
        "Dosya gezgini" to "File explorer",
        "Uzak klasor yolu (bos birak = diskler)" to "Remote folder path (leave blank = drives)",
        "Diskleri listele" to "List drives",
        "Klasoru listele" to "List folder",
        "Ust klasor" to "Parent folder",
        "Telefondan dosya yukle" to "Upload file from phone",
        "Secili dosya: -" to "Selected file: -",
        "Coklu secim kapali." to "Multi-select is off.",
        "Yeni klasor adi" to "New folder name",
        "Mevcut klasorde yeni klasor olustur" to "Create new folder in current folder",
        "Secili oge icin yeni ad" to "New name for selected item",
        "Secili dosyayi calistir" to "Run selected file",
        "Secili dosyayi indir" to "Download selected file",
        "Secili dosyayi onizle" to "Preview selected file",
        "Secimi temizle" to "Clear selection",
        "Secili ogeyi yeniden adlandir" to "Rename selected item",
        "Secili ogeyi sil" to "Delete selected item",
        "Secilen ogeleri toplu sil" to "Delete selected items",
        "Aktarim bekleniyor." to "Waiting for transfer.",
        "Bir klasore dokununca acilir. Uzun basarak oge sec, dosyaya dokunarak calistirma/indirme akisini kullan." to "Tap a folder to open it. Long press to select an item; tap a file to run or download.",
        "Calisan islemler" to "Running processes",
        "Acik uygulamalar" to "Open apps",
        "Tum islemler" to "All processes",
        "Process ara: ad, yayıncı, pencere veya PID" to "Search processes: name, publisher, window, or PID",
        "Secilen process adi buraya gelir" to "Selected process name appears here",
        "Secili process'i kapat" to "Close selected process",
        "Sistem bilgisi" to "System information",
        "Sistem bilgilerini yenile" to "Refresh system information",
        "Yenile" to "Refresh",
        "Canli baslat" to "Start live",
        "Canli durdur" to "Stop live",
        "Sistem bilgileri burada gorunecek." to "System information will appear here.",
        "Clipboard ve klavye" to "Clipboard and keyboard",
        "Clipboard metni" to "Clipboard text",
        "Clipboard gonder" to "Send clipboard",
        "Clipboard oku" to "Read clipboard",
        "Temizle" to "Clear",
        "Clipboard senkronizasyonunu ac" to "Enable clipboard sync",
        "Clipboard senkronizasyonu kapali." to "Clipboard sync is off.",
        "Clipboard senkronizasyonu icin once bir PC sec." to "Select a PC first for clipboard sync.",
        "Klavye ile gonderilecek metin" to "Text to send via keyboard",
        "Metni yaz" to "Type text",
        "Mouse" to "Mouse",
        "Touchpad alanı istekleri throttle'lar; normal kişisel kullanımda limiti çok sert zorlamaz." to "The touchpad throttles requests; normal personal use should not hit the limit too hard.",
        "Drag modu kapali" to "Drag mode off",
        "Drag modu acik" to "Drag mode on",
        "Orta tik" to "Middle click",
        "Yukari" to "Up",
        "Asagi" to "Down",
        "Sola" to "Left",
        "Saga" to "Right",
        "Sol tik" to "Left click",
        "Sag tik" to "Right click",
        "Scroll +" to "Scroll +",
        "Scroll -" to "Scroll -",
        "Kamera" to "Camera",
        "Secili PC'deki kamerayi sec, tek kare al veya canli izle." to "Choose a camera on the selected PC, capture a frame, or start live viewing.",
        "Secili PC'deki kamerayi sec, tek kare al veya canli izle. Not: Kamera LED'i donanim/surucu tarafindan yonetilir; uygulama LED'in yanmamasini garanti edemez." to "Choose a camera on the selected PC, capture a frame, or start live viewing. Note: the camera LED is controlled by hardware/driver; the app cannot guarantee it stays off.",
        "Kamera secimi" to "Camera selection",
        "Kamera listesini yenile" to "Refresh camera list",
        "Kalite" to "Quality",
        "Canli mod" to "Live mode",
        "Ayna modu" to "Mirror mode",
        "Tek kare al" to "Capture frame",
        "Canli kamera izle" to "Start live camera",
        "Kamerayi durdur" to "Stop camera",
        "Kamera kapali." to "Camera is off.",
        "Kamera icin once bir PC sec." to "Select a PC first for camera.",
        "Kamera onizleme" to "Camera preview",
        "Ekran goruntusu" to "Screen capture",
        "Screenshot iste" to "Request screenshot",
        "Buyut / ac" to "Zoom / open",
        "Screenshot indir" to "Download screenshot",
        "Resim / screenshot secip yukle" to "Choose and upload image / screenshot",
        "Orijinal canli onizleme" to "Original live preview",
        "1080p canli onizleme baslat" to "Start 1080p live preview",
        "Canli onizlemeyi durdur" to "Stop live preview",
        "Canli ekran onizlemesi kapali." to "Live screen preview is off.",
        "Canli ekran onizlemesi icin once bir PC sec." to "Select a PC first for live screen preview.",
        "Son sonuc" to "Latest result",
        "Son komut sonucu burada gorunecek." to "The latest command result will appear here.",
        "Log" to "Log",
        "Yaklasik limit bilgisi burada gorunecek." to "Estimated limit information will appear here.",
        "Yaklasik limit bilgisi eslesme sonrasi gorunur. Not: request sayisi tahminidir; R2 icin sabit gunluk veri limiti yoktur." to "Estimated limit information appears after pairing. Note: request count is approximate; R2 has no fixed daily data limit here.",
        "Mobil surum bilgisi yukleniyor." to "Mobile version information is loading.",
        "Son 5 bildirim" to "Last 5 notifications",
        "Son 5 bildirim burada gorunecek." to "The last 5 notifications will appear here.",
        "Merkezi yenile" to "Refresh center",
        "Tumunu okundu yap" to "Mark all as read",
        "Arka plan izni onerilir" to "Background permission recommended",
        "Ilk kullanim" to "First use",
        "Bu uygulamayi ilk defa mi kullaniyorsunuz?" to "Are you using this app for the first time?",
        "Hayir" to "No",
        "Evet ilk defa kullaniyorum" to "Yes, I am using it for the first time",
        "Ilk Kurulum Rehberi" to "Initial Setup Guide",
        "Kapat" to "Close",
        "Indir" to "Download",
        "Sec" to "Select",
        "Yukleniyor..." to "Loading...",
        "Orijinal" to "Original",
        "Canli oturum" to "Live session",
        "Kare kare ac" to "Frame by frame",
        "Ayna" to "Mirror",
    )

    private val phraseMap = linkedMapOf(
        "P2P ekran" to "P2P screen",
        "P2P kamera" to "P2P camera",
        "P2P process ikonlari" to "P2P process icons",
        "Telefon mikrofonu PC hoparlorune aktariliyor." to "Phone microphone is streaming to the PC speaker.",
        "Ses cihazlari yenilendi." to "Audio devices refreshed.",
        "P2P sinyal baglantisi" to "P2P signaling connection",
        "DataChannel acik" to "DataChannel is open",
        "veri akisi bekleniyor" to "waiting for data flow",
        "varsayilan" to "default",
        "ilk frame" to "first frame",
        "fallback" to "fallback",
        "baglantisi kuruluyor" to "connection is starting",
        "baglandi" to "connected",
        "hatasi" to "error",
        "hata" to "error",
        "Kamera" to "Camera",
        "Ekran" to "Screen",
        "Canli" to "Live",
        "canli" to "live",
        "baslatiliyor" to "starting",
        "durdur" to "stop",
        "kapali" to "off",
        "acik" to "on",
    )

    private val regexRules = listOf<Pair<Regex, (MatchResult) -> String>>(
        Regex("""^Mobil surum: (.+)$""") to { m -> "Mobile version: ${m.groupValues[1]}" },
        Regex("""^Secili PC: (.+)$""") to { m -> "Selected PC: ${m.groupValues[1]}" },
        Regex("""^Tum islemler \((\d+)\)$""") to { m -> "All processes (${m.groupValues[1]})" },
        Regex("""^Secili (\d+) process'i kapat$""") to { m -> "Close ${m.groupValues[1]} selected processes" },
        Regex("""^Process secildi: (.+)$""") to { m -> "Process selected: ${m.groupValues[1]}" },
        Regex("""^Process ikonlari (P2P|Worker) ile isteniyor \((.+)\): (\d+)\.$""") to { m -> "Requesting process icons via ${m.groupValues[1]} (${m.groupValues[2]}): ${m.groupValues[3]}." },
        Regex("""^Process ikonlari (P2P|Worker) sonucu: (\d+)/(\d+) yuklendi, (\d+) bos, (\d+) bozuk, (\d+) eksik\.$""") to { m -> "Process icons ${m.groupValues[1]} result: ${m.groupValues[2]}/${m.groupValues[3]} loaded, ${m.groupValues[4]} blank, ${m.groupValues[5]} invalid, ${m.groupValues[6]} missing." },
        Regex("""^Process ikon istegi atlandi \((.+)\): gorunen process yok\.$""") to { m -> "Process icon request skipped (${m.groupValues[1]}): no visible process." },
        Regex("""^Process ikon istegi atlandi \((.+)\): eslesmis PC yok\.$""") to { m -> "Process icon request skipped (${m.groupValues[1]}): no paired PC." },
        Regex("""^Process ikon istegi atlandi \((.+)\): eksik=(\d+), bekleyen=(\d+), bos-isaretli=(\d+), cache=(\d+)\.$""") to { m -> "Process icon request skipped (${m.groupValues[1]}): missing=${m.groupValues[2]}, in-flight=${m.groupValues[3]}, marked-blank=${m.groupValues[4]}, cache=${m.groupValues[5]}." },
        Regex("""^Process ikonlari yeniden istenecek: (\d+)\.$""") to { m -> "Process icons will be requested again: ${m.groupValues[1]}." },
        Regex("""^Process ikonlari alinamadi: (.+)$""") to { m -> "Process icons could not be loaded: ${m.groupValues[1]}" },
        Regex("""^P2P process ikonlari alinamadi, Worker deneniyor: (.+)$""") to { m -> "P2P process icons failed; trying Worker: ${m.groupValues[1]}" },
        Regex("""^P2P process ikon sonucu eksik kaldigi icin Worker ile tamamlanacak: (\d+)\.$""") to { m -> "P2P process icon result was incomplete; completing via Worker: ${m.groupValues[1]}." },
        Regex("""^Process one aliniyor: (.+) \((\d+)\)$""") to { m -> "Bringing process to front: ${m.groupValues[1]} (${m.groupValues[2]})" },
        Regex("""^Process one alinamadi: (.+)$""") to { m -> "Could not bring process to front: ${m.groupValues[1]}" },
        Regex("""^Process one alindi: (.+)$""") to { m -> "Process brought to front: ${m.groupValues[1]}" },
        Regex("""^Windows ses cikisi secildi: (.+)$""") to { m -> "Windows audio output selected: ${m.groupValues[1]}" },
        Regex("""^Ses seviyesi (\d+)$""") to { m -> "Volume level ${m.groupValues[1]}" },
        Regex("""^Ses: (\d+) / 100( \(sessiz\))?$""") to { m ->
            if (m.groupValues[2].isNotBlank()) "Volume: ${m.groupValues[1]} / 100 (muted)" else "Volume: ${m.groupValues[1]} / 100"
        },
        Regex("""^Yaklasik kalan request \(son 24 saat\): (.+)$""") to { m -> "Approx. remaining requests (last 24h): ${m.groupValues[1]}" },
        Regex("""^Yaklasik kullanilan request: (.+)$""") to { m -> "Approx. used requests: ${m.groupValues[1]}" },
        Regex("""^Aktarilan veri \(son 24 saat\): (.+)$""") to { m -> "Transferred data (last 24h): ${m.groupValues[1]}" },
        Regex("""^(.+) -> komut kuyruga alindi\.(.*)$""") to { m -> "${m.groupValues[1]} -> command queued.${m.groupValues[2]}" },
        Regex("""^(.+) -> P2P DataChannel ile gonderildi\.$""") to { m -> "${m.groupValues[1]} -> sent over P2P DataChannel." },
        Regex("""^(.+) icin once bir PC sec\.$""") to { m -> "Select a PC first for ${translate(m.groupValues[1]).lowercase()}." },
        Regex("""^Kamera listesi hazir\. (\d+) kamera bulundu\.$""") to { m -> "Camera list ready. ${m.groupValues[1]} cameras found." },
        Regex("""^(.+) • (.+) • (\d+) x (\d+) • (.+)$""") to { m ->
            "${translate(m.groupValues[1])} • ${m.groupValues[2]} • ${m.groupValues[3]} x ${m.groupValues[4]} • ${translate(m.groupValues[5])}"
        },
    )

    fun install(root: View?) {
        if (!BuildConfig.FORCE_ENGLISH || root == null || !installedRoots.add(root)) {
            return
        }

        applyToViewTree(root)
        var lastRunAt = 0L
        root.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!root.viewTreeObserver.isAlive) {
                    return true
                }
                val now = SystemClock.uptimeMillis()
                if (now - lastRunAt >= MIN_TRANSLATION_INTERVAL_MS) {
                    lastRunAt = now
                    applyToViewTree(root)
                }
                return true
            }
        })
    }

    fun translate(text: CharSequence?): String {
        val raw = text?.toString().orEmpty()
        if (!BuildConfig.FORCE_ENGLISH || raw.isBlank()) {
            return raw
        }
        return raw.split("\n").joinToString("\n") { translateLine(it) }
    }

    private fun translateLine(line: String): String {
        if (line.isBlank()) {
            return line
        }

        val bulletPrefix = if (line.startsWith("• ")) "• " else ""
        val content = if (bulletPrefix.isNotEmpty()) line.removePrefix(bulletPrefix) else line
        exactMap[content]?.let { return bulletPrefix + it }

        for ((regex, replacement) in regexRules) {
            val match = regex.matchEntire(content) ?: continue
            return bulletPrefix + replacement(match)
        }

        var translated = content
        for ((source, target) in phraseMap) {
            translated = translated.replace(source, target)
        }
        return bulletPrefix + translated
    }

    fun applyToViewTree(root: View?) {
        if (!BuildConfig.FORCE_ENGLISH || root == null) {
            return
        }

        val translatedContentDescription = translate(root.contentDescription)
        if (translatedContentDescription.isNotBlank() && translatedContentDescription != root.contentDescription?.toString()) {
            root.contentDescription = translatedContentDescription
        }

        if (root is TextView) {
            val translatedHint = translate(root.hint)
            if (translatedHint.isNotBlank() && translatedHint != root.hint?.toString()) {
                root.hint = translatedHint
            }

            if (root !is EditText) {
                val translatedText = translate(root.text)
                if (translatedText.isNotBlank() && translatedText != root.text?.toString()) {
                    root.text = translatedText
                }
            }
        }

        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                applyToViewTree(root.getChildAt(index))
            }
        }
    }
}
