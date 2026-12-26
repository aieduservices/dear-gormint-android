# Dear Gormint / Dear Government — Android

[![CI](https://github.com/aieduservices/dear-gormint-android/actions/workflows/ci.yml/badge.svg)](https://github.com/aieduservices/dear-gormint-android/actions/workflows/ci.yml)

Bill the government for every pothole. Mount your phone on your bike, tap **Start Ride**, and the app counts every
jolt (jhatka), prices it (₹10 / ₹50 / ₹200 + ₹250 bad-stretch surcharge), maps it, and emails the responsible authority.

<a href="https://play.google.com/store/apps/details?id=com.app.deargovernment">Get Dear Government on Google Play</a> ·
<a href="https://play.google.com/store/apps/details?id=com.app.deargormint">Dear Gormint</a> · <a href="https://deargormint.com/map">India pothole map</a>

## Why this exists
Every rider in India pays road tax and gets jolts in return. **Dear Gormint** turns those jolts into evidence:
the phone detects potholes, maps them publicly, and drafts a polite, legally grounded email to the authority that
must fix that exact road — NHAI for national highways, the State PWD for state highways, the city corporation and ward
for city roads — with the Ministry of Road Transport and Highways copied.

Our goal: **make road maintenance visible and make the responsible office accountable — with data, not outrage.**

> Inspired by Pankaj Tanwar's original [Dear Gormint](https://github.com/Pankajtanwarbanna/dear-gormint) (@the2ndfloorguy). All credit for the idea goes to him.
> Satire app; not affiliated with any government.

## Join the community
- 💬 [Discussions](https://github.com/aieduservices/dear-gormint-web/discussions): city groups, success stories ("they fixed it!"), questions
- 🗺️ [Live pothole map](https://deargormint.com/map): verify "still there" / "fixed"
- 📇 Help keep the [road-authority directory](https://github.com/aieduservices/dear-gormint-web/blob/main/data/authorities.json) accurate — official sources only
- 🛠️ Read [CONTRIBUTING.md](CONTRIBUTING.md). Every change goes through a pull request approved by the owner.

## Features
- Three tabs (both flavors, 1.4.0): **Home** (start a ride, report a pothole, recent rides; "All rides" opens the
  full history), **Map** (the [India pothole map](https://deargormint.com/map)) and **Feed** (the
  [Citizen reporter feed](https://deargormint.com/next#/videos); dot badge until first opened). Map and Feed are in-app
  WebViews that stay loaded while you switch tabs; web links open inside the app, never in an outside browser (only
  mail, phone and app links go to the phone's apps). "Home" or the system back button returns to Home.
- Create post (Home): opens the post page in the Feed tab. Share text, photos or videos (recorded with the phone's
  camera app, so no camera permission is requested, or picked from the gallery), or link a YouTube video. Posts and
  comments are anonymous unless you switch on "Post as me" / "Comment as me".
- Sign in with Google (1.5.0): in the Feed tab, "Continue with Google" opens the phone's own Google account picker
  (Credential Manager), never a browser or a WebView login page. The app hands the page only a Google ID token, over a
  message bridge that exists solely on https://deargormint.com pages. Email sign-in keeps working, and the session stays
  signed in across app restarts.
- Use my current location (1.6.0): on deargormint.com pages in the Map and Feed tabs, "Use my current location"
  asks for Android location permission when the app does not have it yet, then fills the place down to the ward or
  village. Other sites opened in the tabs never get location.
- Ads (1.7.0): one AdMob anchored banner (about 50 dp) above the bottom tabs on Home and History only. It collapses
  30 seconds after the ad appears and returns on a later Home visit at most every 2 minutes; never on the recording
  screen, the Map/Feed web tabs or forms. Release builds show ads only when ADMOB_APP_ID_<FLAVOR> and
  ADMOB_BANNER_<FLAVOR> are set; debug builds use Google's test IDs. play-services-ads stays on 23.x until the
  project moves to Kotlin 2 (24.x needs it).
- Post updates (1.8.0): the Feed page tells the app which posts you follow (`window.DGApp.watch(...)`, only on
  https://deargormint.com pages; at most 50 posts). Every 15 minutes, when online, WorkManager reads the public
  `/v2/digest` (no device or account identity is sent) and posts one notification per post in the "Post updates"
  channel: new comments, the assistant asking for details, an email draft ready to send, or a status change. What
  was notified is remembered, so nothing is announced twice; following a post never notifies about its past.
  Tapping opens the post in the Feed tab. Android 13+ asks for notification permission the first time you follow.
- Bills go to every office (1.10.0): "Send mail to authorities" and Home pothole reports also ask the API for every
  office responsible for the points (`/v2/bill/recipients`, alongside `/v1/authority/batch`). Their emails join To/Cc
  (deduplicated), and the mail gets an "Offices for these potholes" section listing each office (role, organisation,
  person, email, phone, number of potholes, roads) plus offices that could not be reached and the nearest office the
  mail went to instead. Offline or without that answer the mail is composed as before. The 1.9.0 in-app Google
  research screen (`DGApp.research`) was removed: contacts are now researched by the backend.
- House promos and remote rotation (1.11.0): the Home ad slot now runs one window per visit: the AdMob banner for
  `admobSeconds` after it loads, then a promo for one of our own apps (Zoobi, Area Dost) for `houseSeconds`, then
  nothing for `pauseSeconds` (later Home visits only). Without an ad (no fill, error, 15 s without an answer, or a
  release without AdMob IDs) the promo shows instead. The two never share the screen: the AdView is destroyed before
  the promo appears, and the promo is labelled "From the makers of <app name>" on a different, tinted background.
  Times, on/off switches, regions and promos come from [`app-config.json`](#remote-config). Promos for apps already
  installed are skipped (their packages are listed under `<queries>` in the manifest; add new promo packages there).
  Tapping opens the Play Store (`market://`, https fallback) with an install referrer
  `utm_source=deargormint&utm_medium=house&utm_campaign=<promo id>`. Promos are personalised by state: the app keeps
  the last place it already had a fix for (a ride, a pothole report, "Use my current location"), rounded to 2 decimals,
  in its own storage only. It never asks for location for promos and never sends that place anywhere.
- Background ride recording (foreground service), battery-light accelerometer detection with hardware batching
- Ride map on street/satellite tiles, jolt-intensity chart, open route or jhatkas in Google Maps
- "Mark pothole 📷" with photo during a ride
- "Report a pothole 📷" from Home without a ride: one location fix, optional photo/note/severity, upload to the map
  and/or email the responsible authority; kept under "My reports"
- **Send mail to authorities**: who maintains each road is resolved by the [API](https://github.com/aieduservices/dear-gormint-web)
- Anonymous contributions to the public pothole map (on by default, opt-out switch)
- GPS that starts mid-ride if location is turned on later

## Build
One codebase, two Play listings (Gradle product flavors):

| Flavor | applicationId | Name |
|---|---|---|
| `deargovernment` | `com.app.deargovernment` | Dear Government |
| `deargormint` | `com.app.deargormint` | Dear Gormint |

```bash
./gradlew testDeargovernmentDebugUnitTest testDeargormintDebugUnitTest assembleDebug
```
Release signing is not part of this repository. Debug builds need nothing secret.

## Pull requests
`main` is protected: changes land only through pull requests approved by the code owner, with CI green (build and unit tests).
Releases are built and published privately by the maintainers; no signing keys, store credentials or deployment
configuration exist in this repository or its CI.

Fonts: IBM Plex Sans (SIL OFL, see `FONT-LICENSE.txt`). License: MIT.

## Configuration
The API endpoint is configuration, never committed. For local development set `API_BASE` (or `apiBase=` in git-ignored
`local.properties`); without it the app runs with backend features off.

### Remote config
`https://deargormint.com/app-config.json` (file `web/public/app-config.json` in the web repo, served by GitHub Pages)
controls the Home slot. The app reads it on first start and then at most every 6 hours (30 minutes while it has no good
copy yet), off the main thread, and keeps the last valid copy. Offline or with an invalid file it uses built-in
defaults: the AdMob banner for 30 s, back after 2 minutes, no promos (the 1.10.0 behaviour).

Schema `v: 1`:
- `rotation`: `admobSeconds`, `houseSeconds` (clamped to 5..300), `pauseSeconds` (30..3600), `admob`, `house` (on/off).
- `regions`: `id`, `name`, `lang` (main language), `box` `[minLat, minLon, maxLat, maxLon]`, optional `boxes` (more
  boxes for irregular shapes). The region is the one with the smallest box containing the last known place.
- `promos`: `id`, `package`, `title`, `text` (templates `{region}`, `{lang}`), `cta`, `icon` (https), `weight`,
  `regions` (ids or `null` for everywhere), optional `minVersion` (versionCode), `enabled`, `langs` (languages
  `{lang}` may name), `fallback` `{title, text}` used without a known region or when `{lang}` would be English or a
  language not in `langs`. The pick is weighted among eligible promos and skips the one shown last time.

Debug builds only: to try short durations without publishing, put a config at
`files/debug-app-config.json` in the app's data (`adb shell run-as com.app.deargormint ...`); it replaces the remote
file while present.
