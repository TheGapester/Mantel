# Mantel

Turns an Android tablet (Android 7 or newer) into a photo frame, with photos from
a NAS, from phones on the same Wi-Fi, and from the tablet itself.

Install `Mantel.apk` from the [latest release](https://github.com/TheGapester/Mantel/releases/latest).
After that, Mantel offers new versions in its settings.

## Releasing
Raise `version` in `app/build.gradle.kts`, add an entry at the top of `CHANGELOG.md` and
push to `main`. GitHub Actions tests, builds, signs and publishes it. A push that
doesn't raise the version publishes nothing.

The signing key is only in the `MANTEL_KEYSTORE` repository secret (base64). Without the
key, `./gradlew assembleDebug` still builds a test copy.

## Where things are (`app/src/main/java/com/family/mantel`)
| File | What it does |
|---|---|
| `SlideshowView.kt` | The frame: fade, zoom, clock, touch controls, night mode |
| `Photos.kt` | Finds and opens photos; limits saved NAS photos to 1 GB in total |
| `Nas.kt` | Reads the NAS (SMB 2 and 3), never writes to it |
| `NasLocation.kt` | One of up to five NAS folders: login, photo list, offline copies |
| `UploadServer.kt` | The page phones use to send photos; runs only while its screen is open |
| `Playlist.kt` | Order and shuffle |
| `Screens.kt` | Settings, NAS and phone screens |
| `FrameDream.kt` | Android screensaver |
| `Updates.kt` | Finds and installs new versions from GitHub |
| `Prefs.kt` | Saved settings; the NAS password is encrypted |

## Tests
`./gradlew testDebugUnitTest` also draws each screen into `app/build/screens`.
To test against a real NAS, set `NAS_TEST` (see `NasLiveTest.kt`).
