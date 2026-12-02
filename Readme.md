# Remote Notification

Control a Windows PC from Android. The app can send keyboard and mouse input, show the screen or camera, play PC audio, and transfer files. For notifications and pairing, the Windows agent and Android app connect to a Cloudflare Worker that you run.

## Install 14.4

Choose the Turkish or English setup ZIP from [Releases](https://github.com/Efeumut0/Remote-computer/releases). Extract the whole archive and open the guide at its root. The ZIP includes a built Windows agent, the Android project, and Worker configuration templates.

You need your own Cloudflare and Firebase projects. The guide takes you through D1, optional R2, and FCM. On Windows, install .NET 10 Desktop Runtime x64 and keep the agent's EXE and DLLs together. On Android, build the APK with your own `google-services.json`; the ZIP includes a PowerShell helper for that step. The same helper can sign a release build with your keystore.

[English setup guide](docs/setup-en.md) · [Türkçe kurulum kılavuzu](docs/setup-tr.md)

## Build from this repository

- `desktop/PcRemoteAgent` is the Windows agent. Build on Windows with the .NET 10 SDK.
- `apk` is the Android project. Put your Firebase Android configuration in `apk/app/google-services.json`, then run `apk/build-android.ps1` from PowerShell. See the setup guide for SDK requirements and signing.
- `backend` is the Worker. Run `npm ci`, then `npm run check` and `npm test` from that directory. Use the included Wrangler template to deploy to your own account.

Keep service account files, real Wrangler settings, and signing keystores outside any shared source or release archive.

Thanks to Bektaş Eren for reporting bugs.
