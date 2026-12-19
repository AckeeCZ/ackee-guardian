# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres
to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]
### core
### datastore
### datastore-preferences
### jetpack

## BOM [2.0.0] - 2026-12-19
Every artifact moves to 2.0.0, because the `core` changes below are source-breaking.

- 2.0.0 is binary-compatible with 1.x for code that uses the public artifacts, when all Guardian artifacts resolve
  to the same version. The BOM is the way to ensure this. Mixed versions, for example a 1.x `jetpack` next to a
  2.0.0 `datastore` without the BOM, are not covered, because the internal artifacts they share may change their
  API between releases.
- Deleting the master key or a keyset while the process runs is not supported, because Guardian may keep using
  what it cached in memory until the process restarts. A deletion and reset API is tracked in
  [#25](https://github.com/AckeeCZ/ackee-guardian/issues/25).
- The BOM has required Tink 1.19.0 or newer since 1.2.1, and 2.0.0 keeps that minimum. Apps that update from an
  older BOM get Tink 1.19.0 or newer through it.

### core
#### Added
- `MasterKeyExistenceUnknownException`, a `KeyStoreException` that `MasterKey.getOrCreate` throws when it can't
  check whether the master key exists. No key is generated, and the app may retry the call.

#### Changed
- On API 31+, `MasterKey.getOrCreate` throws `MasterKeyExistenceUnknownException` when the Android KeyStore lookup
  fails, instead of generating a new master key.
- Below API 31, `MasterKey.getOrCreate` also throws `MasterKeyExistenceUnknownException` when the Android KeyStore
  lookup throws.
- Below API 31, when the Android KeyStore reports no master key, `MasterKey.getOrCreate` checks again after 500 ms
  and generates a new key only if the key is still missing. This adds about 0.5 s to the first creation of a master
  key below API 31.
- `MasterKey.getOrCreate` remembers, per alias and for the lifetime of the process, that the master key exists, so
  later calls don't access the Android KeyStore. See the note above on deleting the master key while the process
  runs.
- `SynchronizedAndroidKeyStore.getKey`, `getCertificateChain`, `getCertificate`, `getCreationDate`, `getEntry`
  and `getCertificateAlias` now return nullable types and return `null` for a missing entry, as their `KeyStore`
  counterparts do, instead of throwing a `NullPointerException`. This is source-breaking, but the binary signatures
  don't change. Code that catches that `NullPointerException` and isn't recompiled breaks.

#### Fixed
- `MasterKey.getOrCreate` no longer generates a new master key, replacing the existing one, when the Android
  KeyStore lookup fails on API 31+. A replaced master key made every existing keyset undecryptable.
- Below API 31, `MasterKey.getOrCreate` no longer replaces the master key when the Android KeyStore lookup fails
  only briefly. This is best effort: a lookup error that lasts longer than 500 ms can still replace the key.

### datastore
#### Changed
- A failed keyset write throws `IOException`, where 1.x threw `GeneralSecurityException`.
- Creating or using an encrypted DataStore with the default `MasterKey.getOrCreate()` can throw
  `MasterKeyExistenceUnknownException` when the master key lookup fails (see `core`).

#### Fixed
- Guardian creates a missing keyset itself, encrypted with the master key, so Tink no longer generates the master
  key and never writes a keyset in cleartext. If the master key can't be used while a keyset is created, the call
  throws a `KeyStoreException` and writes no keyset.

### datastore-preferences
#### Changed
- A failed keyset write throws `IOException`, where 1.x threw `GeneralSecurityException`.
- Creating or using an encrypted preferences DataStore with the default `MasterKey.getOrCreate()` can throw
  `MasterKeyExistenceUnknownException` when the master key lookup fails (see `core`).

#### Fixed
- Guardian creates a missing keyset itself, encrypted with the master key, so Tink no longer generates the master
  key and never writes a keyset in cleartext. If the master key can't be used while a keyset is created, the call
  throws a `KeyStoreException` and writes no keyset.

### jetpack
#### Changed
- A failed keyset write throws `IOException`, where 1.x threw `GeneralSecurityException`.
- Creating `EncryptedFile` or `EncryptedSharedPreferences` with the default `MasterKey.getOrCreate()` can throw
  `MasterKeyExistenceUnknownException` when the master key lookup fails (see `core`).

#### Fixed
- Guardian creates a missing keyset itself, encrypted with the master key, so Tink no longer generates the master
  key and never writes a keyset in cleartext. If the master key can't be used while a keyset is created, the call
  throws a `KeyStoreException` and writes no keyset.
- A listener registered on `adaptToSharedPreferences()` no longer stops being notified after a garbage collection
  while the app still references it. The adapter also no longer keeps a registered listener alive until it is
  unregistered, so it holds listeners weakly, as `SharedPreferences` does.

## BOM [1.2.1] - 2025-11-15
### core
#### Changed
- Update dependencies including Kotlin to 2.2.21 and Tink to 1.19.0

### datastore
#### Changed
- Update dependencies including Kotlin to 2.2.21 and Tink to 1.19.0

### datastore-preferences
#### Changed
- Update dependencies including Kotlin to 2.2.21 and Tink to 1.19.0

### jetpack
#### Changed
- Update dependencies including Kotlin to 2.2.21 and Tink to 1.19.0

## BOM [1.2.0] - 2025-09-08
### datastore
#### Added
- Possibility to cache keysets in memory to improve performance of cryptographic operations

### datastore-preferences
#### Added
- Possibility to cache keysets in memory to improve performance of cryptographic operations

### jetpack
#### Added
- Possibility to cache keysets in memory to improve performance of cryptographic operations



## BOM [1.1.0] - 2025-01-17

### core
#### Added
- `AndroidKeyStoreSemaphore` that is used to synchronize all Android KeyStore operations in Guardian
- Abstractions over a few JCA APIs that synchronize operations with Android KeyStore
- Possibility to provide a custom `Semaphore` to `MasterKey`

#### Fixed
- Android KeyStore synchronization in `MasterKey`

### datastore
#### Added
- Possibility to provide a custom `Semaphore` to `encryptedDataStore` and `DataStoreFactory.createEncrypted`

#### Fixed
- Android KeyStore synchronization in `encryptedDataStore` and `DataStoreFactory.createEncrypted`

### datastore-preferences
#### Added
- Possibility to provide a custom `Semaphore` to `encryptedPreferencesDataStore` and `PreferenceDataStoreFactory.createEncrypted`

#### Fixed
- Android KeyStore synchronization in `encryptedPreferencesDataStore` and `PreferenceDataStoreFactory.createEncrypted`

### jetpack
#### Added
- Possibility to provide a custom `Semaphore` to `EncryptedFile` and `EncryptedSharedPreferences`

#### Fixed
- Android KeyStore synchronization in `EncryptedFile` and `EncryptedSharedPreferences`



## BOM [1.0.0] - 2024-12-10

### core
#### Added
- First version of the artifact 🎉

### datastore
#### Added
- First version of the artifact 🎉

### datastore-preferences
#### Added
- First version of the artifact 🎉

### jetpack
#### Added
- First version of the artifact 🎉
