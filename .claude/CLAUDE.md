# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

Ackee Guardian is an Android crypto library: a Kotlin rewrite of Jetpack Security Crypto (data-compatible with it), plus encrypted DataStore variants. It is published to Maven Central as `io.github.ackeecz:guardian-*` artifacts behind a BOM.

## Commands

The JDK must not be Oracle. The fake AndroidKeyStore used in tests fails with `NoSuchProviderException: JCE cannot authenticate the provider` on Oracle JDK. Corretto (used in CI, JDK 21) and JetBrains Runtime work. Use JDK 21 or newer: Robolectric needs it for SDK 36, which `AospKeyStoreSpiBehaviourTest` runs on.
Each Gradle command **ALWAYS** must be run as a standalone command and not part of compound command, so it is properly excluded from sandbox.

```bash
./gradlew preMergeRequestCheck        # everything CI runs on PRs; run before opening a PR
./gradlew detekt
./gradlew testDebugUnitTest -x :app:testDebugUnitTest   # library tests
./gradlew :jetpack:testDebugUnitTest --tests "io.github.ackeecz.guardian.jetpack.prefs.KeysetCachingTest"
./gradlew build-logic:logic:test      # tests for the release/verification Gradle logic
./gradlew apiCheck                    # binary compatibility; run `apiDump` after intentional public API changes
./gradlew prePublishCheck             # release checks (see RELEASING.md)
```

`:app` is not a demo app. It holds tests that run against the artifacts published to `mavenLocal()` at the version in `../lib.properties`. Exclude it from normal builds and tests (`-x :app:...`). It only works after `./gradlew publishToMavenLocal`.

## Module architecture

```
bom ──constraints──> core, datastore, datastore-preferences, jetpack, tink-android
jetpack ──api──> core ──impl──> core-internal
datastore / datastore-preferences ──api──> datastore-core ──api──> core
                                  ──impl──> datastore-core-internal ──> core-internal
```

- `core`: `MasterKey` (ported from Jetpack Security) and `AndroidKeyStoreSemaphore`. Every Android KeyStore-backed JCA operation (`KeyStore`, `KeyGenerator`, `Cipher` with KeyStore keys, …) must go through this semaphore, or use the `Synchronized*` wrappers in `core/keystore/android`. Any new code that touches the KeyStore has to follow this rule.
- `*-internal` modules are published but are not public API. They are excluded from `apiValidation` and expose test fixtures (`src/testFixtures`) that other modules consume via `testImplementation(testFixtures(...))`.
- `datastore-core` holds the public shared DataStore types (`DataStoreCryptoParams`, encryption scheme, keyset config). `datastore-core-internal` holds the `EncryptingSerializer` and the shared abstract `EncryptedDataStoreTest`, which both DataStore modules extend.
- Tink is `compileOnly` (the `ackeecz.guardian.tink` convention plugin). Clients must add `tink-android` themselves, and the BOM only enforces a minimum version. Don't change it to `implementation`/`api`.
- Crypto work is `suspend` and runs off the caller's thread. This is a deliberate break from Jetpack Security: `EncryptedSharedPreferences` is a suspend copy of `SharedPreferences`, and `adaptToSharedPreferences()` is only a blocking escape hatch.

## Build conventions (`../build-logic`)

Modules apply the convention plugins `ackeecz.guardian.*` from the included build `../build-logic/logic` rather than configuring Android or Kotlin directly. Key settings applied there:
- `-Xexplicit-api=strict` and `allWarningsAsErrors`, so every public declaration needs an explicit visibility and return type, and any warning breaks the build.
- minSdk 24, compileSdk 35, JVM target 11.
- Detekt max line length is 150 (`../detekt-config.yml`).

## Testing

- Library tests are JUnit4 + Robolectric (run on the JUnit Platform via the vintage engine) with Kotest assertions. Tests needing the KeyStore extend `AndroidTestWithKeyStore` from `core-internal` test fixtures. It installs `AndroidFakeKeyStoreRule`, a fake `AndroidKeyStore` JCA provider backed by JKS/BouncyCastle, and `getKeyHistory(alias)` exposes key regenerations.
- `build-logic` tests use Kotest specs.
- PRs are expected to include tests and an entry under `## [Unreleased]` in `../CHANGELOG.md`, grouped by artifact (`### core`, `### jetpack`, …).

## Android/KMP Verification Tasks

- Assemble: `assembleDebug`
- Detekt: `detekt`
- Unit tests: `testDebugUnitTest`

## Versioning and release

- Per-artifact versions live in `../lib.properties`, not in the Gradle files. DataStore artifacts share `DATASTORE_VERSION`.
- Releases are triggered by pushing a `bom-<version>` tag (`../.github/workflows/deploy.yml`). Build logic parses this format (`GetTag.BOM_VERSION_TAG_PREFIX`).
- `verifyPublishing` fails if a changed internal module (e.g. `core-internal`) isn't released together with every artifact that depends on it. `checkIfUpdateNeededSinceCurrentTag` lists modules changed since the last tag.
- `preMergeRequestCheck` must stay in sync with `../.github/actions/basic-preflight-check/action.yml`, and `prePublishCheck` with `deploy.yml`. Change both sides together.
