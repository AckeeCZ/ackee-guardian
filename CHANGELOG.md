# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres
to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]
### core
#### Added
- `MasterKeyExistenceUnknownException`, a `KeyStoreException` that `MasterKey.getOrCreate` throws when it can't
  check whether the master key exists. No key is generated, and the app may retry the call.

#### Changed
- On API 31+, `MasterKey.getOrCreate` throws `MasterKeyExistenceUnknownException` when the Android KeyStore lookup
  fails, instead of generating a new master key.
- `SynchronizedAndroidKeyStore.getKey`, `getCertificateChain`, `getCertificate`, `getCreationDate`, `getEntry`
  and `getCertificateAlias` now return nullable types and return `null` for a missing entry, as their `KeyStore`
  counterparts do, instead of throwing a `NullPointerException`. This is source-breaking, but the binary signatures
  don't change. Code that catches that `NullPointerException` and isn't recompiled breaks.

#### Fixed
- `MasterKey.getOrCreate` no longer generates a new master key, replacing the existing one, when the Android
  KeyStore lookup fails on API 31+. A replaced master key made every existing keyset undecryptable.

### datastore
### datastore-preferences
### jetpack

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
