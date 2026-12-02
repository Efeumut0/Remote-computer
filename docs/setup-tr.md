# Uzaktan Bildirim 14.4 — Kendi sunucuna kur

ZIP'i tamamen çıkar. `exe` klasöründe Windows ajanı, `apk` klasöründe Android kaynağı ve `backend` klasöründe Worker kaynağı bulunur. Firebase, Cloudflare ve APK imzalama bilgilerini kendi hesaplarından sağlarsın.

## 1. Gereksinimler

- Windows ajanı için Windows x64 ve .NET 10 Desktop Runtime x64. `exe` klasörünün tamamını birlikte tut.
- Worker için Node.js 22 LTS veya daha yeni desteklenen LTS sürümü, npm ve Cloudflare hesabı.
- Android için JDK 17 veya 21, Android SDK Platform 35 ve güncel SDK Build Tools. Android Studio bunların kurulmasına yardımcı olur.

## 2. Cloudflare Worker

Paketin ana klasöründe PowerShell aç. Her komutu ayrı çalıştır.

```powershell
Set-Location .\backend
npm.cmd ci
npx.cmd wrangler login
npx.cmd wrangler d1 create uzaktanbildirim-db
Copy-Item wrangler.template.jsonc wrangler.jsonc
```

`wrangler.jsonc` içinde `__WORKER_NAME__` yerine Worker adını, `__DATABASE_NAME__` ve `__DATABASE_ID__` yerine Wrangler çıktısındaki D1 adını ve kimliğini yaz. `__CUSTOM_DOMAIN_SECTION__` satırını sil. Sonraki adımlarda config dosyasını ve uzaktaki veritabanı adını kontrol et.

R2 ile büyük dosya aktarımı istersen ilk kopyalama için `wrangler.template.r2.jsonc` kullan. Önce `npx.cmd wrangler r2 bucket create uzaktanbildirim-files` ile bucket oluştur ve `__BUCKET_NAME__` alanını doldur.

```powershell
npx.cmd wrangler d1 migrations apply DEVICE_DB --remote
npx.cmd wrangler deploy
```

Çıktıdaki HTTPS Worker adresini kaydet. Tarayıcıda adresin sonuna `/health` ekleyerek Worker'ın yanıt verdiğini kontrol et.

## 3. Firebase ve bildirimler

1. Kendi Firebase projende Android uygulaması ekle. Paket adı `com.uzaktanbildirim.mobile` olmalı. İndirdiğin Android `google-services.json` dosyasını `apk/app` içine koy.
2. FCM HTTP v1 için yetkili hizmet hesabını aynı projede ayarla. Worker'a `FIREBASE_PROJECT_ID`, `FIREBASE_CLIENT_EMAIL` ve `FIREBASE_PRIVATE_KEY` değerlerini Cloudflare **Secrets** olarak ekle. Özel PEM anahtarının tamamını sakla. Hizmet hesabı dosyasını ve imzalama anahtarını paket dışında tut.
3. Google Cloud Credentials ekranında APK'daki istemci anahtarının yalnız gerekli Firebase API'lerine izin verdiğini kontrol et. Bu anahtarı ücretli veya Firebase dışı API'lerle paylaşma. Android uygulama kısıtı eklediysen paket adı ve kullandığın imza parmak izini kaydet. Derlemeden sonra gerçek cihazda token kaydı ve test bildirimiyle doğrula.

## 4. Android derleme ve imza

Paketin ana klasörüne dön. Kendi telefonunda test etmek için:

ZIP'in SHA-256 değerini güvenilir yayın manifestiyle karşılaştırdıktan sonra Windows betiği engelliyorsa, yalnız bu dosya için `Unblock-File -LiteralPath .\apk\build-android.ps1` kullan. Aşağıdaki `RemoteSigned` ayarı komutu çalıştıran PowerShell oturumuna uygulanır.

```powershell
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\apk\build-android.ps1
```

Sonuç `apk/app/build/outputs/apk/debug/app-debug.apk` olur. Dağıtım için daha önceki release anahtarın varsa aynı anahtarı kullan. İlk kez oluşturacaksan JDK'nın `keytool.exe` komutunu normal terminalde çalıştır. Aşağıdaki yol örnektir. Klasör önceden var olmalı ve ZIP dışında olmalı.

```powershell
keytool.exe -genkeypair -keystore C:\Private\uzaktanbildirim-release.p12 -storetype PKCS12 -alias uzaktanbildirim -keyalg RSA -keysize 3072 -validity 10000
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\apk\build-android.ps1 -KeystorePath C:\Private\uzaktanbildirim-release.p12 -KeyAlias uzaktanbildirim
```

Şifreler araçların yerel isteminde girilir. Betik APK'yı hizalar, imzalar ve imzayı doğrular. Çıktı `apk/app/build/outputs/apk/release/app-release-signed.apk` olur. Anahtarı ve şifreyi güvenli biçimde yedekle. Android, farklı imzalı bir APK'yı mevcut kurulumun üzerine kabul etmeyebilir.

## 5. Eşleştirme ve ilk kontrol

1. `exe/PcRemoteAgent.exe` dosyasını çalıştır. Yöneticilik istemi Windows ajanının çalışma şeklinin parçasıdır. Kendi HTTPS Worker adresini gir ve bağlan.
2. Kendi derlediğin APK'yı telefona yükle. Aynı Worker adresi ve ajandaki eşleşme koduyla eşleş.
3. Önce PC'nin çevrimiçi göründüğünü, ardından bir test bildiriminin geldiğini doğrula. Ajan bağlanmıyorsa Worker adresini ve D1 bağını kontrol et. Bildirim gelmiyorsa Worker'daki FCM projesini ve hizmet hesabı yetkisini Android yapılandırmasıyla karşılaştır.
