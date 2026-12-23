# Contributing to Lampyris

Thank you for your interest in Lampyris. Bug reports, ideas and pull requests are welcome. You can write in English or
Czech.

Lampyris is **not open source**. It is published under the [PolyForm Strict License 1.0.0](LICENSE.md), which does
not allow changes to the software. This document adds a limited permission so that you can prepare pull requests,
and it explains the terms under which your contributions are accepted. Please read it before you start.

## Additional permission for contributions

In addition to the PolyForm Strict License 1.0.0, the licensor (Libor Vymětalík) grants you permission to:

1. fork this repository on GitHub and make changes to the software in your fork, and
2. build and run your changed version on your own devices, to develop and test it,

**solely to prepare contributions submitted as pull requests to
[github.com/vymak/lampyris](https://github.com/vymak/lampyris)**. You may keep your fork and reuse it for further pull
requests.

This permission does **not** allow you to:

- distribute your changed version or builds of it (APK, AAB or any other form), for example through app stores,
  websites or file sharing,
- publish or maintain your changed version as a separate project, or present it as your own work,
- use the name "Lampyris" or its logo for any other project,
- remove or change copyright and license notices.

Anything that this permission and the license do not allow remains reserved. If you need something else, contact
info@vymak.cz.

## Contributor License Agreement (CLA)

Before your first pull request can be merged, you need to sign the
[Lampyris Individual Contributor License Agreement](CLA.md). You sign it only once; you will be asked again only if
a new version of the agreement is published.

Signing is handled by [CLA Assistant](https://cla-assistant.io). When you open a pull request, it adds a comment
with a link. Sign in with your GitHub account, fill in the short form (name, e-mail and whether you sign for yourself
or for your employer) and accept the agreement. The pull request then gets a passing `license/cla` check.

In short, the CLA says that:

- the contribution is your own work, or you have the right to submit it;
- it contains no third-party code unless that code is clearly marked in the pull request and comes under a permissive
  license (for example MIT, BSD or Apache-2.0) that allows it to be distributed as part of Lampyris;
- you grant the licensor a perpetual, worldwide, non-exclusive, royalty-free and irrevocable license to use,
  reproduce, modify, publish, distribute and sublicense your contribution, and to license it under any terms,
  including the PolyForm Strict License 1.0.0, other licenses and commercial terms, plus a matching patent license;
- you expect no payment for the contribution.

You keep the copyright to your contribution, and your authorship stays visible in the git history. The full text in
[CLA.md](CLA.md) is what applies.

The data from the form and your GitHub user name are stored by CLA Assistant, a service provided by SAP, and are
visible to the licensor. They are used only to keep a record of who signed the agreement.

## Reporting bugs and suggesting features

Use [Issues](https://github.com/vymak/lampyris/issues). For a bug, please include:

- the app version (**Nastavení → O aplikaci**) and your Android version and device,
- your Firefly III version,
- the steps to reproduce it, and what you expected to happen,
- screenshots, if they help.

**Never post your Personal Access Token, Google AI Studio key, server address or real financial data.** If you can,
reproduce the problem in Demo mode, which uses sample data only.

### Security issues

Do not report security vulnerabilities in a public issue. Send them to info@vymak.cz instead.

## Before you start working

For anything bigger than a small fix, open an issue first and describe what you want to change. It saves you work if
the change does not fit the app or is already in progress.

## Development setup

Requirements:

- Android Studio with its bundled JDK (JBR),
- an Android device or emulator with Android 8.0 (API 26) or newer,
- a recent Git: this repository uses the SHA-256 object format, which older Git versions and some Git tools cannot
  read.

Build and test (Git Bash):

```bash
export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The debug build has the `applicationId` `cz.vymak.lampyris.debug`, so it can run alongside the release version. Lampyris
Plus starts locked in it, like for everybody; "Buy" only simulates the purchase and the Plus screen can lock it again.
With `-Plampyris.plusUnlocked` (or the line `lampyris.plusUnlocked=true` in your own `~/.gradle/gradle.properties`) a fresh
installation starts unlocked, for work on the screens behind it.

GitHub Actions ([.github/workflows/ci.yml](.github/workflows/ci.yml)) runs the unit tests and lint on every push to
`main` and on every pull request, on Linux with UTC and an English locale. A pull request should pass it.

You do not need a Firefly III server for most work: Demo mode has in-memory sample data. If you test against a server,
use a separate test instance or a dedicated test user, never your real finances.

The optional write integration tests (`LiveServerWriteTest`) read the server address and token from
`test-server.env` (see `test-server.env.example`). They refuse to run as the instance owner or on an account with
more than 200 transactions, and they clean up after themselves:

```bash
FIREFLY_LIVE_TESTS=1 ./gradlew :app:testDebugUnitTest --tests '*LiveServerWriteTest*'
```

## Coding conventions

[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) is the source of truth. The most important rules:

- **Stack:** Kotlin, Jetpack Compose, Material 3, manual DI through `AppContainer`. Do not change library versions or
  add new dependencies without discussing it in an issue first.
- **Language:** code, identifiers and comments are in English. UI texts are in string resources: English in
  `app/src/main/res/values/strings_<feature>.xml`, Czech in `app/src/main/res/values-cs/strings_<feature>.xml`, with the
  feature's prefix (`dashboard_`, `tx_`, `editor_`, …). Every new text goes into both languages
  (`TranslationsTest` checks it). No hard-coded strings in Kotlin.
- **Screens:** `XScreen` + `XViewModel` + `XUiState` in the feature package, with the signatures listed in
  ARCHITECTURE.md.
- **Money:** always `BigDecimal`, formatted only through `ui/format`. Never `Double` for amounts.
- **Dates:** `java.time`.
- **Errors:** catch `FireflyException` and always rethrow `CancellationException`.
- **Security:** never log, display or store the Personal Access Token or the AI key in plain text. Never log the
  `Authorization` header.
- **Accessibility:** content descriptions on icon buttons, touch targets of at least 48 dp, and amounts never told
  apart by colour alone.
- **Tests:** add JUnit 5 tests for new logic (mappers, ViewModels, formatting). Use synthetic fixtures in
  `app/src/test/resources/fixtures`, never real API responses.

Firefly III API details that were verified against the server are in [docs/API_NOTES.md](docs/API_NOTES.md) and
[docs/API_MANAGEMENT_NOTES.md](docs/API_MANAGEMENT_NOTES.md).

## Pull requests

1. Create a branch from `main` in your fork.
2. Keep one pull request to one topic. Large changes are easier to review in smaller steps.
3. Make sure the build, unit tests and lint pass.
4. Write commit messages in English, with a short subject in the imperative mood ("Fix budget limit rounding").
5. In the pull request, describe what you changed and why, and link the related issue.
6. For UI changes, add screenshots taken in **Demo mode**, in both light and dark theme if the change affects colours.
7. Confirm the checklist in the pull request template and sign the CLA when CLA Assistant asks you to.

I review pull requests in my free time, so it may take a while. I may ask for changes, or decline a contribution that
does not fit the direction of the app.

## Conduct

Be respectful and constructive. Personal attacks and harassment are not tolerated in issues, pull requests or
anywhere else in this project.
