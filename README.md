# fastscan-testers — automated UI testers for «الماسح السريع» (Mobi FastScan)

A copy of [mobile-agent-testers](https://github.com/pierridotite/mobile-agent-testers)
set up to test the Android app «الماسح السريع» (package `com.mahmoud.fastscanner`,
label "Mobi FastScan"), the fast document scanner made for a phone on a stand
over an A4 sheet.

## What is in this repo

- `app/` — the app source under test, build 1.40, as exported from the build.
  It is the same app, with one difference: **debug signing only**. No release
  key, no keystore, no `signing.properties`, no password is here.
- `briefs/fastscan.md` — the mission the testers follow. It forbids signing in
  to, uploading to, or sending anything to the company portal the app talks to,
  and it says to use dummy credentials only.
- everything else — the testers themselves, from the template above (MIT).

The app stores its portal login encrypted on the device; nothing of that is in
this repository, and no document or patient data is included.

## How a run would work

`Actions → Agent testers → Run workflow` with:

- `app_dir`: `app`
- `app_id`: `com.mahmoud.fastscanner`
- `android_build`: `bash build-ci.sh`
- `apk_path`: `out/app-debug.apk`
- `android_personas`: one persona at a time (the free Gemini quota allows one)
- `ios_personas`: `none`
- `brief`: `briefs/fastscan.md`
- `model`: the model the testers run on (a key goes in the `GEMINI_API_KEY` secret)

`app/build-ci.sh` builds the APK on the runner with the Android SDK's own
`aapt2`, `d8`, `zipalign` and `apksigner`: it packs `assets/` and the arm64
native runtime in `libs/arm64-v8a/` into the APK.

Results are encrypted with `results_public.pem` before upload; decrypt them
with the private key held outside this repository:

```bash
bash scripts/collect.sh <run id> /path/to/results_private.pem
```

## Licence

The testers are MIT licensed, see `LICENSE`. The app in `app/` is not part of
that licence.
