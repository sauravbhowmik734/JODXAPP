# Contributing to JODX

Thank you for your interest in **JODX**.

> **Pull requests go to the `beta` branch, not `main`.** `beta` is where new work lands and what beta testers get builds from; `main` only moves when a tested `beta` is released.

## How can I contribute?

### 1. Reporting bugs

- Check the [existing issues](https://github.com/sauravbhowmik734/JODXAPP/issues) first.
- Use the **Bug report** template and include steps to reproduce, expected vs. actual behavior, device + Android version, and screenshots/recordings if visual.

### 2. Suggesting enhancements

- Open an issue with the **Feature request** template before writing code for anything non-trivial. Describe the problem it solves and how it might work.

### 3. Pull requests

1. **Branch from `beta` and open the pull request against `beta`.** A fresh clone starts on it. A PR opened against `main` will be retargeted before review.
2. **For anything bigger than a small fix, open an issue first** so the approach can be agreed before you spend time on it. [ROADMAP.md](ROADMAP.md) lists what is planned and what is deliberately out of scope.
3. **Read [CLAUDE.md](CLAUDE.md) before you write code.** It holds the rules that are bugs to break even when the build passes (no hardcoded colors, how streams are fetched, how a new setting is wired). The reasoning for each area is in [docs/](docs/), and UI work follows [DESIGN.md](DESIGN.md).
4. **Keep a pull request to one topic** and fill in the PR template, including screenshots or a recording for anything visible.
5. **If someone using the app would notice your change, end the commit message with a `Changelog:` section** — one `- ` bullet per change, in plain words for a user, not a developer:

```text
Fix the queue jumping back to the top after a reorder

Changelog:
- Fixed the queue scrolling back to the top after you move a song.
```

A pull request from a fork does not get a CI build on its own (building it means running the fork's Gradle build with this project's runners); a maintainer builds it when reviewing. Once merged into `beta`, a signed build goes out to beta testers.

## Development setup

```bash
# 1. Clone the repo
git clone https://github.com/sauravbhowmik734/JODXAPP.git
cd JODXAPP

# 2. Set up your local config
cp local.properties.example local.properties
# then edit local.properties: set sdk.dir, and your OWN keystore values for
# local signing (see KEYSTORE-README.txt — you do NOT need the project's
# production keystore to build and run a debug/local version)

# 3. Make the Gradle wrapper executable (Linux/macOS)
chmod +x gradlew

# 4. Sync & build a debug APK
./gradlew assembleDebug

# 5. Install it on a connected device/emulator
./gradlew installDebug
```

Or open the folder directly in **Android Studio** (latest stable) and let Gradle sync.

Requires **JDK 17+** and the **Android SDK** — Android Studio installs both automatically.

## Security

Never commit `local.properties`, the `keystore/` folder, API keys, or any other credential. See [SECURITY.md](SECURITY.md) for how to report a vulnerability privately.

## Code of Conduct

This project and everyone participating in it is governed by the [Contributor Covenant](CODE_OF_CONDUCT.md). By participating, you are expected to uphold it.

## License

By contributing, you agree that your contributions will be licensed under the project's **GNU General Public License v3.0 (GPL-3.0)**, the same license as the rest of JODX. See [LICENSE](LICENSE).
