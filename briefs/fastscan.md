# Brief: «الماسح السريع» (Mobi FastScan), one short session — READ THE RULES FIRST

Read AGENT_BRIEF.md first: its tools, rules and final report files all apply.
Only the mission changes, and it is short on purpose: about 12 actions, then
write the report.

## Hard rules for this app (no exceptions)

- **Never sign in to anything and never send anything.** The app has a flow that
  uploads scanned PDFs to a company portal (`smc.smcegy.com`). Do **not** log in,
  do **not** upload, do **not** press any send/submit button there. If a
  username and password are asked for, use `test@example.com` / `Test1234` only
  if you must, then stop and report what the screen asks for, and go back.
- No real documents. Use the emulator's fake camera scene or the app's own
  sample, never anything personal.

## The app

«الماسح السريع» (package `com.mahmoud.fastscanner`, label "Mobi FastScan"), an
Arabic scanner made for speed: a phone on a stand over an A4 sheet, pages
turned by hand, each page cropped, filtered and saved as its own PDF into a
session folder under `Downloads`.

Note for the tester: the Android manifest sets `supportsRtl="false"`, and the
text-recognition engine that ships with the APK is built for arm64 phones only,
while this emulator is x86_64. So:
- judge the layout as it actually appears on this phone (is the Arabic laid out
  right-to-left, or is it mirrored/wrong?);
- if a scan step stops with an error the moment it starts recognising text,
  write down the exact message and continue with the rest of the flow: that is
  the missing arm64 library on an emulator, and it is worth knowing how the app
  behaves when it happens.

## Mission (about 12 actions)

1. Launch the app and screenshot what you land on (01).
2. Go through the first-run steps and every permission dialog, and note whether
   the app explains why it needs them (02, 03).
3. Start a new session with the default folder name.
4. Take or import ONE page and look at the crop/preview screen (04, 05).
5. Find where the saved PDF went and open that screen (06). Do not open the portal.
6. Write `results/<persona>/report.md` and `findings.json` now.

What matters most: Arabic right-to-left layout, cut or overlapping text, buttons
hidden behind the keyboard or the system navigation bar, whether a first-time
user understands the permissions, and whether the crop screen is usable.
