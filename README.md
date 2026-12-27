# Travel Companion

An Android app for travelling in India, made with scooty and car rides in mind.

© 2026 Arunachalam AR C. See [LICENSE](LICENSE).

| Places | Route | Trip |
|---|---|---|
| <img src="docs/places.png" width="240" alt="Suggested places near New Delhi"> | <img src="docs/route.png" width="240" alt="Route from New Delhi to Sultanpur National Park on the map"> | <img src="docs/trip.png" width="240" alt="Saved trip with its map and weather"> |

<img src="docs/place-to-route.gif" width="240" alt="From a suggested place to its route">

## What it does

- Suggests places to go that suit your vehicle, your likes and the time you have
- Picks a route for your scooty, bike or car, with food, breaks and night-ban warnings
- Keeps a trip's map on the phone, for places with no signal
- Talks with you hands-free, and can guide you turn by turn to a stop it suggests
- Shows emergency numbers, petrol bunks and mechanics under **Need help**

## Just try it

You need an Android phone (Android 8 or newer, 64-bit ARM, which most recent phones are).

1. Open [Releases](https://github.com/ArunachalamARC21/travel-companion/releases/latest) on your phone and download the `.apk` file.
2. Tap it. Android asks you to allow installs from your browser; allow it. You may see an "unknown app" warning.
3. Get a free key from [Google AI Studio](https://aistudio.google.com/apikey).
4. In the app, open **Profile > Gemini key** and paste it.
5. Open **Profile > Preferences** and set your home town. It starts as New Delhi.

Without a key you still get places (ranked on the phone) and routes. The voice companion needs the key.

**Songs don't work in this APK.** Spotify needs its own setup for each build, so for songs you have to build the app yourself (see below).

**Found a wrong place or road rule?** [Open an issue](https://github.com/ArunachalamARC21/travel-companion/issues).

## For developers

You need Android Studio (it brings the JDK and the Android SDK).

1. Clone this repository and open the folder in Android Studio.
2. Copy the lines of `local.properties.example` into `local.properties` and fill in your keys.
3. Connect your phone with USB debugging on, then press **Run**. Or run `./gradlew installDebug`.

If you installed the APK from Releases, uninstall it first: your build is signed with a different key.

### Spotify

Songs need a Spotify Premium account and a client ID from the [developer dashboard](https://developer.spotify.com/dashboard).
In your Spotify app's settings, add the redirect URI `com.travelassistant://spotify`, the Android
package `com.travelassistant` and the SHA-1 of your signing key (`./gradlew signingReport`).
Only users you add to your Spotify app can sign in.

## Before you rely on it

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
