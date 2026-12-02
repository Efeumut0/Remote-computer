namespace PcRemoteAgent;

internal static class GettingStartedGuide
{
    internal sealed class GuideSection
    {
        public GuideSection(string title, params string[] paragraphs)
        {
            Title = title;
            Paragraphs = paragraphs;
        }

        public string Title { get; }

        public IReadOnlyList<string> Paragraphs { get; }
    }

    public static IReadOnlyList<GuideSection> Sections { get; } =
    [
        new(
            "1. Paketi hazirla",
            "ZIP dosyasini tamamen cikarin. Ilk kurulum komutlari ana klasordeki surum notlarinda yer alir.",
            "Windows'ta .NET 10 Desktop Runtime (x64) kurulu olmali. exe klasorunun tamamini ve alt klasorlerini birlikte tutun."
        ),
        new(
            "2. Worker ve Firebase",
            "Cloudflare Worker'i kendi hesabinizda kurun. D1 zorunlu, R2 istege baglidir.",
            "Bildirimler icin Worker'a Android APK ile ayni Firebase projesinde gonderim yetkisi verin."
        ),
        new(
            "3. Android ve eslestirme",
            "Android proje dosyalarina kendi google-services.json dosyanizi ekleyin ve apk/build-android.ps1 ile derleyin.",
            "PC ajaninda ve Android uygulamasinda ayni Worker adresini kullanin. Windows ajaninin eslesme kodunu Android'e girin."
        )
    ];
}
