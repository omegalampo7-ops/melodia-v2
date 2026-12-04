# Recognition audit

Branch: `feat/recognition-engine`. Nothing here is merged to main. Written before any code change, from the repository as it stands at `c7e49fd`.

## The app as it is

- Kotlin 2.2.10, Jetpack Compose, single Android module, AGP 9.1.1, compileSdk 36, minSdk 24, targetSdk 36.
- 2,011 lines of Kotlin in 11 files. No backend of its own: the app calls Deezer and iTunes search directly, plus a Chromaprint native library (`libmelodiafp.so`, arm64 and x86_64) built on the device.
- Identification path today: text search over Deezer/iTunes; for a picked file, the file's tags are read and the tags become the query.

## Why recognition fails, with the line that proves it

### 1. Links were never implemented
The search box promises a link: placeholder "اسم أغنية أو لينك يوتيوب" (MainActivity.kt:276). `submit()` passes the raw string to the search engine, so a YouTube URL is searched as a literal text query and comes back with nothing.

There is no URL parser anywhere in the app source. The only link code in the repository is a unit test, `app/src/test/java/com/melodia/CatalogTest.kt`, which calls `Catalog.linkKind`, `Catalog.parseYouTubeOEmbed`, `Catalog.parseSpotifyOEmbed`. No `Catalog` class exists in `app/src/main` (`rg "object Catalog|class Catalog" app/src/main` returns nothing). So the link feature was written as a test and never as code, and that test cannot compile.

### 2. Local files fail whenever the tags are weak
Picking a file computes a fingerprint and then throws it away:

- MainActivity.kt:248 computes `Fingerprint.of(ctx, uri)`, MainActivity.kt:249 logs it, and nothing else uses it.
- `Fingerprint.lookup()` (Fingerprint.kt:55) is the AcoustID call. It is defined and never called from anywhere in the app.
- Even if it were called, the key is empty: `buildConfigField("String", "ACOUSTID_KEY", "\"\"")` in app/build.gradle.kts:36, and `lookup` returns null on a blank key before any request.
- With no title tag the flow stops with "الملف ده مفيهوش اسم أغنية" (MainActivity.kt:250-254).

Net effect: an untagged file can never be identified, and a tagged file is only as good as its tags. The fingerprint, the most reliable signal the app already owns, is never used.

### 3. There is no microphone path at all
`AndroidManifest.xml` requests INTERNET only. There is no RECORD_AUDIO permission, no `AudioRecord` or `MediaRecorder` call, and no recording UI in the code. Microphone recognition is not broken; it does not exist.

### 4. Nothing checks any of this
`app/src/test` holds `CatalogTest.kt` and `DspTest.kt`. There is no `.github/workflows` directory, so no build or test ever runs. `./gradlew test` cannot pass while CatalogTest references a class that is not in the build.

## Provider reality, checked against the providers' own pages today

| Provider | What it needs | Free tier | Verdict for this app |
|---|---|---|---|
| AudD | API token from their dashboard. Standard endpoint: file up to 10 MB, about 12 s analysed. | First 300 requests free, then $2-5 per 1,000 | Works only after a token; free for 300 calls, then costs money |
| ACRCloud | Account + project credentials | 14-day free trial with full API access, no card, then paid and priced on request | Trial only; cannot be a permanent free provider |
| ShazamKit | Android AAR plus an Apple developer token, which needs an Apple Developer Program membership | Membership is paid | Cannot ship without a paid membership |
| AcoustID + Chromaprint | Free API key after registration (the `client` parameter) | Free for non-commercial use, about 3 requests/second; commercial use needs a paid licence | The only identification provider usable today at no cost, and the native library is already in the APK |
| AHA Music | No public developer API | - | Out of scope: no scraping, no private endpoints |

So the honest starting position: with no money spent, exactly one provider (AcoustID) can be switched on, and only after a free key is registered. Everything else needs either a token that costs money after a small free allowance, or a paid membership.

## What I will build, in stages, each with a test

- Stage 0 - make the tree honest: give `CatalogTest` a real `Catalog` to test or drop it, and add a CI workflow that runs `./gradlew test assembleDebug`.
- Stage 1 - link resolvers with no paid API: parse and validate the URL, then resolve artist and title from the platform's public oEmbed or metadata API (YouTube, SoundCloud, TikTok, Spotify, Apple Music, Deezer, direct audio URLs), and feed the existing text search. Spotify and Apple links are metadata, not audio, and are treated as such.
- Stage 2 - switch on the fingerprint path that already exists: wire `Fingerprint.lookup` into the file flow as the fallback when tags are missing, with the free AcoustID key supplied at build time (not committed), and honest messages when the key is absent or the service is rate-limited.
- Stage 3 - the orchestrator: a provider interface with priority order, timeouts, retry, fallback, circuit breaker, cache, duplicate-request guard and structured logs, with the working adapters (metadata search, AcoustID) plus an AudD adapter that stays disabled until a token exists. A timeout is never reported as "no match", and no title is ever invented.
- Stage 4 - only with his approval, because it costs money: AudD token (300 free calls first), ACRCloud trial, ShazamKit membership.

## Boundaries

No scraping of AHA Music or any other site, no private endpoints, no DRM bypass, no audio downloaded from Spotify, Apple Music or YouTube. A link is resolved through public metadata and the existing catalogue search; recognition of downloaded audio is not part of this work.
