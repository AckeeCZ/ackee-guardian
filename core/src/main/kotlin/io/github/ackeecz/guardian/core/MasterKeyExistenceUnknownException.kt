package io.github.ackeecz.guardian.core

import java.security.KeyStoreException

/**
 * Thrown by [MasterKey.getOrCreate] when the check whether the master key exists in the Android
 * KeyStore fails, so it is not known whether the key exists. The original error is the [cause].
 *
 * No key was generated, so an existing master key was left untouched. The error may be temporary,
 * and the app may retry the call.
 */
public class MasterKeyExistenceUnknownException(
    message: String,
    cause: Throwable,
) : KeyStoreException(message, cause)
