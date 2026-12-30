# enfilade-mobile

Native Android client for **enfilade** built with **Kotlin + Jetpack Compose + AndroidX Media3**.

Includes:
- Background audio playback (`ExoPlayer` + `MediaLibraryService`)
- Lock-screen / Bluetooth media controls & audio focus
- **Android Auto** media descriptor (`automotive_app_desc.xml`) — works sideloaded for free with Android Auto Developer Mode ("Unknown sources")
- Native `/api/v1` client (contract defined in `enfilade-spec`) with short-lived signed `?st=` stream tokens

## License

Apache-2.0 — see [LICENSE](LICENSE).

## Local Setup

Open in **Android Studio** (or set `JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"` and `ANDROID_HOME="$HOME/Library/Android/sdk"`).
Create `local.properties` (gitignored) with:

```properties
sdk.dir=/Users/<you>/Library/Android/sdk
```

## Android Auto (Sideload, $0)
1. Install the debug APK on your phone.
2. Open **Android Auto** settings → tap **Version** 10 times to unlock Developer Mode.
3. In Developer Settings, enable **Unknown sources**.
4. `enfilade` appears automatically in Android Auto via `EnfiladeMediaService`.
