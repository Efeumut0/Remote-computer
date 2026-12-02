using System.Text.RegularExpressions;

namespace PcRemoteAgent;

internal static class UiLocalizer
{
    private static readonly IReadOnlyDictionary<string, string> ExactMap = new Dictionary<string, string>(StringComparer.Ordinal)
    {
        ["Kaydet / Baglan"] = "Save / Connect",
        ["Windows ile otomatik baslat (yonetici olarak)"] = "Start with Windows (as administrator)",
        ["Gorunmez mod (tray ikonu dahil gizle)"] = "Invisible mode (hide including tray icon)",
        ["Ilk kurulum rehberi"] = "Initial setup guide",
        ["Gorev Zamanlayici rehberi"] = "Task Scheduler guide",
        ["Ajan Durumu"] = "Agent status",
        ["Baglanti"] = "Connection",
        ["Durum"] = "Status",
        ["Esleme kodu"] = "Pairing code",
        ["Kod gecerlilik"] = "Code validity",
        ["Esleme durumu"] = "Pairing status",
        ["Son hata"] = "Last error",
        ["Esleme kodunu yenile"] = "Refresh pairing code",
        ["Kodu kopyala"] = "Copy code",
        ["Eslemeyi kaldir"] = "Remove pairing",
        ["Ayar dosyasini ac"] = "Open settings file",
        ["Canli kayit"] = "Live log",
        ["Surum"] = "Version",
        ["Uzaktan Bildirim Ajan"] = "Remote Notification Agent",
        ["Uzaktan Bildirim"] = "Remote Notification",
        ["Mor temali, yonetici yetkili Windows kontrol ajani"] = "Purple-themed Windows control agent with administrator privileges",
        ["Bagli"] = "Connected",
        ["Bagli degil"] = "Not connected",
        ["Eslendi"] = "Paired",
        ["Esleme bekliyor"] = "Waiting for pairing",
        ["Hizli menu"] = "Quick menu",
        ["Tray kontrol paneli"] = "Tray control panel",
        ["Hazir"] = "Ready",
        ["Hazirlaniyor"] = "Preparing",
        ["Worker URL henuz girilmedi"] = "Worker URL has not been entered yet",
        ["Pencereyi ac"] = "Open window",
        ["Ana paneli yeniden goster"] = "Show the main panel again",
        ["Ayar dosyasini ac"] = "Open settings file",
        ["Kayitli config dosyasini incele"] = "Review the saved config file",
        ["Cikis"] = "Exit",
        ["Ajan baglantisini kapat ve cik"] = "Close the agent connection and exit",
        ["Hata"] = "Error",
        ["Bekle"] = "Wait",
        ["Ilk kullanim"] = "First use",
        ["Bu uygulamayi ilk defa mi kullaniyorsunuz?"] = "Are you using this app for the first time?",
        ["Evet dersen ayrintili ilk kurulum rehberi acilacak. Hayir dersen normal sekilde devam edeceksin. Rehbere daha sonra ana penceredeki butondan yine ulasabilirsin."] = "If you choose Yes, the detailed initial setup guide will open. If you choose No, the app will continue normally. You can still open the guide later from the main window.",
        ["Hayir"] = "No",
        ["Evet ilk defa kullaniyorum"] = "Yes, I am using it for the first time",
        ["Ilk Kurulum Rehberi"] = "Initial Setup Guide",
        ["Kapat"] = "Close",
        ["Gorev Zamanlayici Rehberi"] = "Task Scheduler Guide",
        ["PowerShell'i kopyala"] = "Copy PowerShell command",
        ["PowerShell komutu panoya kopyalandi."] = "The PowerShell command was copied to the clipboard.",
        ["Kopyalandi"] = "Copied",
        ["Bu uygulama requireAdministrator olarak calistigi icin klasik Startup klasoru veya basit Run kaydi yeterli olmaz. En saglam ve guncel yol, Gorev Zamanlayici uzerinden en yuksek yetkiyle bir Scheduled Task olusturmaktir."] = "Because this app runs with requireAdministrator, the classic Startup folder or a simple Run entry is not enough. The most reliable and up-to-date approach is to create a Scheduled Task with the highest privileges.",
        ["En kolay yol:"] = "The easiest way:",
        ["1. Ana penceredeki 'Windows ile otomatik baslat' kutusunu isaretle."] = "1. Check 'Start with Windows' in the main window.",
        ["2. 'Kaydet / Baglan' butonuna bas."] = "2. Click 'Save / Connect'.",
        ["3. Uygulama senin yerine ayni scheduled task kaydini olusturur veya gunceller."] = "3. The app will create or update the same scheduled task entry for you.",
        ["Elle GUI ile kurulum:"] = "Manual GUI setup:",
        ["1. Win + R bas ve taskschd.msc yaz."] = "1. Press Win + R and type taskschd.msc.",
        ["2. Sag taraftan 'Create Task' sec."] = "2. Select 'Create Task' from the right side.",
        ["3. General sekmesi:"] = "3. General tab:",
        ["   - Name: UzaktanBildirimAgent"] = "   - Name: UzaktanBildirimAgent",
        ["   - 'Run only when user is logged on' secili olabilir"] = "   - 'Run only when user is logged on' can stay selected",
        ["   - 'Run with highest privileges' kutusunu isaretle"] = "   - Check 'Run with highest privileges'",
        ["4. Triggers sekmesi:"] = "4. Triggers tab:",
        ["   - 'New' de"] = "   - Click 'New'",
        ["   - Begin the task: 'At log on'"] = "   - Begin the task: 'At log on'",
        ["   - Istersen sadece mevcut kullanici icin ayarla"] = "   - Optionally limit it to the current user",
        ["5. Actions sekmesi:"] = "5. Actions tab:",
        ["   - Action: 'Start a program'"] = "   - Action: 'Start a program'",
        ["6. Kaydet ve gorevi bir kez manuel calistirarak test et."] = "6. Save it and test by running the task once manually.",
        ["Not:"] = "Notes:",
        ["- Eski schtasks /create komutlari bu senaryoda kolayca yanlis quote edilir."] = "- Old schtasks /create commands are easy to quote incorrectly in this scenario.",
        ["- schtasks, bazi /ru kullanımlarinda parola isteyebilir; bu nedenle burada ScheduledTasks PowerShell cmdlet'leri daha guvenli bir yol."] = "- In some /ru cases, schtasks may ask for a password; because of that, the ScheduledTasks PowerShell cmdlets are safer here.",
        ["PowerShell ile manuel kurulum:"] = "Manual setup with PowerShell:",
        ["Kontrol komutu:"] = "Check command:",
        ["Worker URL kaydedildi."] = "Worker URL saved.",
        ["Kopyalanacak esleme kodu yok."] = "There is no pairing code to copy.",
        ["Esleme kodu panoya kopyalandi."] = "Pairing code copied to the clipboard.",
        ["Kaldirilacak aktif bir esleme yok."] = "There is no active pairing to remove.",
        ["Windows ile otomatik baslatma acildi."] = "Start with Windows enabled.",
        ["Windows ile otomatik baslatma kapatildi."] = "Start with Windows disabled.",
        ["Worker URL bekleniyor"] = "Waiting for Worker URL",
        ["Yeniden baglaniyor"] = "Reconnecting",
        ["Uyku moduna geciyor"] = "Going to sleep",
        ["Uyku modundan dondu"] = "Woke from sleep",
        ["Kayit kontrol ediliyor"] = "Checking registration",
        ["Baglanti hatasi"] = "Connection error",
        ["WebSocket baglaniyor"] = "Connecting WebSocket",
        ["Baglandi"] = "Connected",
        ["Baglanti kesildi"] = "Connection closed",
        ["Bilinmeyen baglanti hatasi"] = "Unknown connection error",
        ["Baglanti gecici olarak karsi tarafca kapatildi. Ajan yeniden baglaniyor."] = "The connection was closed temporarily by the other side. The agent is reconnecting.",
    };

    private static readonly (Regex Regex, Func<Match, string> Replacer)[] RegexRules =
    [
        (new Regex("^Kaydetme hatasi: (.+)$", RegexOptions.Compiled), m => $"Save error: {m.Groups[1].Value}"),
        (new Regex("^Esleme kodu yenilenemedi: (.+)$", RegexOptions.Compiled), m => $"Could not refresh pairing code: {m.Groups[1].Value}"),
        (new Regex("^Esleme kaldirilamadi: (.+)$", RegexOptions.Compiled), m => $"Could not remove pairing: {m.Groups[1].Value}"),
        (new Regex("^Clipboard izleme hatasi: (.+)$", RegexOptions.Compiled), m => $"Clipboard monitoring error: {m.Groups[1].Value}"),
        (new Regex("^Guc olayi gonderilemedi: (.+)$", RegexOptions.Compiled), m => $"Could not send power event: {m.Groups[1].Value}"),
        (new Regex(@"^Windows kapanis bildirimi gonderildi\.$", RegexOptions.Compiled), _ => "Windows shutdown notification sent."),
        (new Regex(@"^Oturum kapatma bildirimi gonderildi\.$", RegexOptions.Compiled), _ => "Logoff notification sent."),
        (new Regex("^Oturum bitis bildirimi gonderilemedi: (.+)$", RegexOptions.Compiled), m => $"Could not send session ending notification: {m.Groups[1].Value}"),
        (new Regex("^Program/script: (.+)$", RegexOptions.Compiled), m => $"   - Program/script: {m.Groups[1].Value}"),
        (new Regex("^Start in: (.+)$", RegexOptions.Compiled), m => $"   - Start in: {m.Groups[1].Value}"),
        (new Regex("^Son hata: (.+)$", RegexOptions.Compiled), m => $"Last error: {m.Groups[1].Value}"),
        (new Regex("^PC kaydi hazir: (.+)$", RegexOptions.Compiled), m => $"PC registration ready: {m.Groups[1].Value}"),
        (new Regex("^Komut alindi: (.+)$", RegexOptions.Compiled), m => $"Command received: {m.Groups[1].Value}"),
        (new Regex("^Baglanti sorunu: (.+)$", RegexOptions.Compiled), m => $"Connection issue: {m.Groups[1].Value}"),
        (new Regex("^Detayli log dosyasi: (.+)$", RegexOptions.Compiled), m => $"Detailed log file: {m.Groups[1].Value}"),
        (new Regex("^Detayli log dosyasi hazir: (.+)$", RegexOptions.Compiled), m => $"Detailed log file ready: {m.Groups[1].Value}"),
        (new Regex("^PC kayit istegi gonderiliyor\\.$", RegexOptions.Compiled), _ => "Sending PC registration request."),
        (new Regex("^Worker WebSocket adresi alindi: (.+)$", RegexOptions.Compiled), m => $"Worker WebSocket URL received: {m.Groups[1].Value}"),
        (new Regex("^Esleme kaldirildi: (.+)$", RegexOptions.Compiled), m => $"Pairing removed: {m.Groups[1].Value}"),
        (new Regex("^Esleme kodu yenilendi: (.+)$", RegexOptions.Compiled), m => $"Pairing code refreshed: {m.Groups[1].Value}"),
        (new Regex("^Yerel clipboard degisikligi algilandi \\((\\d+) karakter\\)\\.$", RegexOptions.Compiled), m => $"Local clipboard change detected ({m.Groups[1].Value} chars)."),
        (new Regex("^Yerel clipboard baglanti sonrasi esitlendi \\((\\d+) karakter\\)\\.$", RegexOptions.Compiled), m => $"Local clipboard was synced after reconnect ({m.Groups[1].Value} chars)."),
        (new Regex("^Bagli$", RegexOptions.Compiled), _ => "Connected"),
        (new Regex("^Bagli degil$", RegexOptions.Compiled), _ => "Not connected"),
        (new Regex("^Eslendi$", RegexOptions.Compiled), _ => "Paired"),
        (new Regex("^Esleme bekliyor$", RegexOptions.Compiled), _ => "Waiting for pairing"),
    ];

    public static bool IsEnglishEnabled { get; } = DetectEnglishMode();

    public static string T(string? text)
    {
        var raw = text ?? string.Empty;
        if (!IsEnglishEnabled || string.IsNullOrWhiteSpace(raw))
        {
            return raw;
        }

        return string.Join(Environment.NewLine, raw.Replace("\r\n", "\n", StringComparison.Ordinal).Split('\n').Select(TranslateLine));
    }

    public static void Apply(Control? root)
    {
        if (!IsEnglishEnabled || root == null)
        {
            return;
        }

        ApplyControl(root);
    }

    private static void ApplyControl(Control control)
    {
        switch (control)
        {
            case TextBox textBox:
                if (!string.IsNullOrWhiteSpace(textBox.PlaceholderText))
                {
                    textBox.PlaceholderText = T(textBox.PlaceholderText);
                }
                if (textBox.ReadOnly && !string.IsNullOrWhiteSpace(textBox.Text))
                {
                    textBox.Text = T(textBox.Text);
                }
                break;
            case RichTextBox richTextBox:
                if (!string.IsNullOrWhiteSpace(richTextBox.Text))
                {
                    richTextBox.Text = T(richTextBox.Text);
                }
                break;
            default:
                if (!string.IsNullOrWhiteSpace(control.Text))
                {
                    control.Text = T(control.Text);
                }
                break;
        }

        if (control.ContextMenuStrip != null)
        {
            ApplyToolStripItems(control.ContextMenuStrip.Items);
        }

        foreach (Control child in control.Controls)
        {
            ApplyControl(child);
        }
    }

    private static void ApplyToolStripItems(ToolStripItemCollection items)
    {
        foreach (ToolStripItem item in items)
        {
            if (!string.IsNullOrWhiteSpace(item.Text))
            {
                item.Text = T(item.Text);
            }

            if (item is ToolStripDropDownItem dropDownItem)
            {
                ApplyToolStripItems(dropDownItem.DropDownItems);
            }
        }
    }

    private static string TranslateLine(string line)
    {
        if (string.IsNullOrWhiteSpace(line))
        {
            return line;
        }

        var bulletPrefix = line.StartsWith("• ", StringComparison.Ordinal) ? "• " : string.Empty;
        var content = bulletPrefix.Length == 0 ? line : line[2..];

        if (ExactMap.TryGetValue(content, out var exact))
        {
            return bulletPrefix + exact;
        }

        foreach (var (regex, replacer) in RegexRules)
        {
            var match = regex.Match(content);
            if (match.Success)
            {
                return bulletPrefix + replacer(match);
            }
        }

        return bulletPrefix + content;
    }

    private static bool DetectEnglishMode()
    {
        try
        {
            var languageFile = Path.Combine(AppContext.BaseDirectory, "ui-language.txt");
            if (File.Exists(languageFile))
            {
                var raw = File.ReadAllText(languageFile).Trim();
                if (raw.Equals("en", StringComparison.OrdinalIgnoreCase) || raw.Equals("english", StringComparison.OrdinalIgnoreCase))
                {
                    return true;
                }
            }

            var baseDirectory = Path.GetFullPath(AppContext.BaseDirectory);
            return baseDirectory.Contains("UzaktanBildirimKurulum-English", StringComparison.OrdinalIgnoreCase)
                || baseDirectory.Contains("package-English", StringComparison.OrdinalIgnoreCase);
        }
        catch
        {
            return false;
        }
    }
}
