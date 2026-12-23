# Boyboard

Boyboard is a fork of [FUTO Keyboard](https://keyboard.futo.tech/) with offline
voice input built in, powered by
[Marmalade STT](https://github.com/maxwhipw/marmalade-stt-android) — an
on-device speech-to-text engine, so the mic key dictates with models that run
entirely on the phone: no network, no audio leaving the device.

**This is modified software.** Boyboard modifies FUTO Keyboard; per the
[FUTO Source First License 1.1](LICENSE.md), this section is the required
prominent notice that the software has been modified. All original copyright
and licensing notices are kept, and the original payment functionality is
deliberately preserved (the license forbids removing or obscuring it).

## What changed

- **Embedded speech engine.** Marmalade STT is embedded as the `stt-core`
  module and drives FUTO's existing dictation UI: the mic key opens the usual
  voice-input surface, and recognized text is committed through the IME's
  normal input transaction. Engine models are not in the APK — they download
  at runtime (Settings → Voice input → Speech engine, or the first-run
  welcome). Two Parakeet engines are offered: Ultra (25 languages, ~670 MB)
  and 110M (English, ~137 MB, for small or slow phones).
- **First-run welcome.** A new install is greeted with the engine pick, with
  a recommendation computed from the phone's language, RAM and measured speed
  (Marmalade's engine recommender). Tapping the mic with no engine installed
  guides to the engine picker instead of failing silently.
- **Memory lifecycle.** The engine's model is held while the dictation window
  is open, released on Android's memory-trim signal, with a short warm hold
  so back-to-back dictations start fast.
- **Name.** The unstable flavor's app name is "Boyboard"; the stable and
  Play Store flavors keep FUTO's name and branding.

## Design decisions

### Voice input UI: FUTO's surface, not Marmalade's

Boyboard keeps FUTO's dictation surface (the `RecognizerView` action window)
instead of porting Marmalade's own voice interface. FUTO's surface is proven
in production: recognized text goes through the IME's input transaction, so
dictation edits text around the cursor without corrupting it, keyboard and
IME lifecycle are handled correctly, and behavior is predictable across apps.
Marmalade's panel was found unreliable in testing — it broke text insertion
and editing in ways that made it worse than the status quo — so an earlier
plan to port it was cancelled. The engine work is embedded *under* FUTO's UI
rather than replacing it.

### Two engines, recommendation-based

Boyboard's settings surface the two Parakeet engines rather than Marmalade's
full catalog: Ultra for accuracy, 110M for phones that can't carry it or for
English-only dictation. Marmalade's recommender picks between them — or
another catalog engine, for languages those don't cover — based on the phone,
and the first-run welcome presents its choice with a one-line why.

### Kept from upstream

The payment functionality (a license requirement — and FUTO's support of the
project deserves it), FUTO's settings structure, and the whisper code paths
(left unused by Boyboard's dictation, kept so reverting stays clean). Boyboard
changes are additive files plus small edits marked with "Boyboard:" comments,
so upstream merges stay easy.

## Licensing

- FUTO Keyboard: [FUTO Source First License 1.1](LICENSE.md) — use,
  modification and distribution are permitted for non-commercial purposes;
  payment functionality must be preserved.
- Marmalade STT: MIT, (c) 2026 marmalade-stt contributors.
- sherpa-onnx: Apache 2.0 (k2-fsa); ONNX Runtime: MIT (Microsoft).
- The full third-party list is in the app: Settings → Credits.

---

# FUTO Keyboard

The goal is to make a good modern keyboard that stays offline and doesn't spy on you. This keyboard is a fork of [LatinIME, The Android Open-Source Keyboard](https://android.googlesource.com/platform/packages/inputmethods/LatinIME), with significant changes made to it.

Check out the [FUTO Keyboard website](https://keyboard.futo.tech/) for downloads and more information.

The code is licensed under the [FUTO Source First License 1.1](LICENSE.md).

## Nightly builds

Usually, a build close to the current master is available at [https://dl.keyboard.futo.org/nightly.apk](https://dl.keyboard.futo.org/nightly.apk). Read more about it here: https://docs.keyboard.futo.tech/improvements/nightly

The "Check for updates manually" button in the nightly build will check against the latest nightly, allowing you to get updated this way. It's recommended to check it once immediately after first installation in case an older version got downloaded due to CDN cache.

## Issue tracking and contributing

Please check the GitHub repository to report issues: [https://github.com/futo-org/android-keyboard/](https://github.com/futo-org/android-keyboard/)

The source code is hosted on our [internal GitLab](https://gitlab.futo.org/keyboard/latinime) and mirrored to [GitHub](https://github.com/futo-org/android-keyboard/). As registration is closed on our internal GitLab, we use GitHub instead for issues and pull requests.

If you want to help translate the app, please do so via our Pontoon instance: https://i18n-keyboard.futo.org/

Due to custom license, pull requests to this repository require signing a [CLA](https://cla.futo.org/) which you can do after opening a PR. Contributions to the [layouts repo](https://github.com/futo-org/futo-keyboard-layouts) don't require CLA as they're Apache-2.0

Please do not submit AI-generated pull requests, as these tend to make the codebase more difficult to understand. Pull requests made with clear heavy use of AI may be closed without comment. Please also avoid using AI to write issues, and try to explain it in your own words instead.

## Layouts

If you want to contribute layouts, check out the [layouts repo](https://github.com/futo-org/futo-keyboard-layouts).

## Building

When cloning the repository, you must perform a recursive clone to fetch all dependencies:
```
git clone --recursive https://gitlab.futo.org/keyboard/latinime.git
```

If you forgot to specify recursive clone, use this to fetch submodules:
```
git submodule update --init --recursive
```

You can then open the project in Android Studio and build it that way, or use gradle commands:
```
./gradlew assembleUnstableDebug
./gradlew assembleStableRelease
```

## APK signing

For official FUTO Keyboard versions, you can verify the APK's signing key fingerprint for integrity.

```
Signing key fingerprint for all versions except Google Play:

MD5: 3A:BB:71:C6:BB:E4:92:27:B1:E3:5D:81:01:48:6A:B0
SHA1: 5D:15:B3:6E:C9:6A:96:28:41:09:DD:62:93:0D:9C:39:9F:5F:06:43
SHA-256: 74:3F:AD:58:64:AB:C4:26:50:0B:2D:C2:C4:7C:8A:D3:24:CB:CD:16:03:3F:80:16:99:48:41:35:63:74:F9:95

```

## Maven repository

We have our own maven repository for a few customized dependencies and libraries. The source code for each one is available on our [Forgejo](https://code.futo.org/keyboard/-/packages)