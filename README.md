# Travel Companion

An Android travel app for India: place suggestions, routes by vehicle, turn-by-turn, offline maps,
songs and a voice companion.

© 2026 Arunachalam AR C. See [LICENSE](LICENSE).

## You need

- Android Studio (it brings the JDK and the Android SDK)
- An Android phone, Android 8 or newer, with a 64-bit ARM processor
- A free Gemini API key from https://aistudio.google.com/apikey
- Optional, for songs: a Spotify Premium account and a client ID from https://developer.spotify.com/dashboard

## Run it

1. Clone this repository and open the folder in Android Studio.
2. Copy the lines of `local.properties.example` into `local.properties` and fill in your keys.
3. Connect your phone with USB debugging on, then press **Run**.

Or from a terminal: `./gradlew installDebug`.

Without a Gemini key, places are ranked on the phone and the AI features say a key is needed.
You can also add a key inside the app: **Profile > Gemini key**.

### Spotify

In your Spotify app's settings, add the redirect URI `com.travelassistant://spotify`, the Android
package `com.travelassistant` and the SHA-1 of your signing key (`./gradlew signingReport`).
Only users you add to your Spotify app can sign in.

## Before you use it

- It starts with New Delhi as the home town. Change it under **Profile > Preferences**.
- Place, route and town searches use free public OpenStreetMap servers. Keep use light, and put your
  own contact or app name in `USER_AGENT` if you publish a build.
- Night bans, access rules and famous places listed in the code cover parts of Tamil Nadu and Kerala.
  They may be out of date: check before you travel.
- Gemini's free tier may use what you send to improve Google's products.

## Third-party parts

- Map and place data © OpenStreetMap contributors (ODbL)
- Noto Sans map glyphs (SIL Open Font License)
- Spotify App Remote library in `app/libs` (Apache License 2.0)
- MapLibre, Valhalla and the other libraries listed in `gradle/libs.versions.toml`, under their own licences
