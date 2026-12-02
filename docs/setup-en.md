# Remote Notification 14.4 — Self-hosted setup

Extract the entire ZIP. The `exe` folder contains the Windows agent, `apk` contains the Android source, and `backend` contains the Worker source. Supply your own cloud configuration and Android signing key.

## 1. Prerequisites

- Windows x64 with .NET 10 Desktop Runtime x64. Keep the whole `exe` directory together.
- Node.js 22 LTS or a newer supported LTS, npm, and a Cloudflare account.
- JDK 17 or 21, Android SDK Platform 35, and current SDK Build Tools. Android Studio can install these.

## 2. Cloudflare Worker

From the extracted package root, run each command separately in PowerShell.

```powershell
Set-Location .\backend
npm.cmd ci
npx.cmd wrangler login
npx.cmd wrangler d1 create remote-notification-db
Copy-Item wrangler.template.jsonc wrangler.jsonc
```

Replace `__WORKER_NAME__`, `__DATABASE_NAME__`, and `__DATABASE_ID__` in `wrangler.jsonc` with your own values. The database command prints its name and ID. Remove the `__CUSTOM_DOMAIN_SECTION__` line. Check the configuration and remote database before continuing.

For optional R2 file transfer, use `wrangler.template.r2.jsonc` for the initial copy, create a bucket with `npx.cmd wrangler r2 bucket create remote-notification-files`, and fill in `__BUCKET_NAME__`.

```powershell
npx.cmd wrangler d1 migrations apply DEVICE_DB --remote
npx.cmd wrangler deploy
```

Save the HTTPS Worker URL from the deployment output and check its `/health` endpoint in a browser.

## 3. Firebase notifications

1. Register the Android package `com.uzaktanbildirim.mobile` in your own Firebase project. Download its Android configuration to `apk/app/google-services.json`.
2. Set up a service account with FCM HTTP v1 sending permission in that Firebase project. Add `FIREBASE_PROJECT_ID`, `FIREBASE_CLIENT_EMAIL`, and `FIREBASE_PRIVATE_KEY` as Cloudflare Worker secrets. Store the full private PEM key. Keep service account JSON and signing keystores outside the package.
3. Check that the Android client key allows only the required Firebase APIs in Google Cloud Credentials. If applying Android app restrictions, register the actual package name and signer fingerprint. Verify token registration and a real push notification on a phone.

## 4. Android build and signing

Return to the package root. Build a private test APK with:

After checking the ZIP SHA-256 against the trusted release manifest, use `Unblock-File -LiteralPath .\apk\build-android.ps1` if Windows has marked the helper as downloaded. The `RemoteSigned` setting below applies to the PowerShell process running the command.

```powershell
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\apk\build-android.ps1
```

The output is `apk/app/build/outputs/apk/debug/app-debug.apk`. For distribution, reuse your existing release key if you have one. On first release you can generate a key with the JDK tool. The example directory must already exist outside the package.

```powershell
keytool.exe -genkeypair -keystore C:\Private\remote-notification-release.p12 -storetype PKCS12 -alias uzaktanbildirim -keyalg RSA -keysize 3072 -validity 10000
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\apk\build-android.ps1 -KeystorePath C:\Private\remote-notification-release.p12 -KeyAlias uzaktanbildirim
```

Enter passwords only in the local tool prompts. The script aligns, signs, and verifies `apk/app/build/outputs/apk/release/app-release-signed.apk`. Back up the key and password securely. Android may reject an update signed with a different key.

## 5. Pair and test

1. Run `exe/PcRemoteAgent.exe` and enter your HTTPS Worker URL. The Windows agent requests administrator privileges.
2. Install your APK, enter the same Worker URL, and pair using the code shown by the Windows agent.
3. Check that the PC appears online and that a test notification arrives. For registration problems, check the URL and D1 binding. For notification problems, check the Worker FCM credentials against the APK's Firebase project.
