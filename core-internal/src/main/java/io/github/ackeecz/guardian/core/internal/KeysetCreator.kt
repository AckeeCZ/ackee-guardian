package io.github.ackeecz.guardian.core.internal

import android.content.Context
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import com.google.crypto.tink.integration.android.AndroidKeystoreKmsClient
import com.google.crypto.tink.subtle.Hex
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.KeyStoreException
import java.util.concurrent.ConcurrentHashMap

/**
 * Creates a missing keyset, encrypted with the master key, in the format that Tink's [AndroidKeysetManager]
 * reads. Tink then only reads keysets and never runs its own create path, which checks the master key with
 * `KeyStore.containsAlias`, can generate a new master key, and falls back to a cleartext keyset when it can't
 * use the Android KeyStore.
 *
 * The locks are per instance, so all callers must share one instance. [TinkPrimitiveProvider] holds it.
 */
internal class KeysetCreator(private val ioDispatcher: CoroutineDispatcher) {

    private val keysetLocks = ConcurrentHashMap<TinkPrimitiveProvider.KeysetId, Mutex>()

    /**
     * Does nothing if the prefs file already has [TinkPrimitiveProvider.KeysetConfig.alias], encrypted or in
     * cleartext. The lock is in-process only, so one prefs file used from several processes is not supported.
     *
     * @throws KeyStoreException when the master key can't be loaded or used. Nothing is written then.
     * @throws IOException when the keyset can't be written
     */
    suspend fun createIfMissing(params: TinkPrimitiveProvider.Params) {
        val keysetConfig = params.keysetConfig
        // Loading the prefs file, generating the keyset and the blocking commit() must not run on the caller's thread,
        // which may be the main thread.
        withContext(ioDispatcher) {
            keysetLocks.getOrPut(keysetConfig.keysetId) { Mutex() }.withLock {
                val prefs = params.context.applicationContext.getSharedPreferences(keysetConfig.prefsName, Context.MODE_PRIVATE)
                if (prefs.contains(keysetConfig.alias)) return@withLock

                val keysetHandle = KeysetHandle.generateNew(keysetConfig.keyTemplate)
                val encryptedKeyset = encryptWithMasterKey(keysetHandle, params.masterKeyUri, params.keyStoreSemaphore)
                val committed = prefs.edit().putString(keysetConfig.alias, Hex.encode(encryptedKeyset)).commit()
                if (!committed) {
                    throw IOException("Failed to write keyset ${keysetConfig.alias} to SharedPreferences ${keysetConfig.prefsName}")
                }
            }
        }
    }

    private suspend fun encryptWithMasterKey(
        keysetHandle: KeysetHandle,
        masterKeyUri: String,
        keyStoreSemaphore: Semaphore,
    ): ByteArray = keyStoreSemaphore.withPermit {
        try {
            val masterKeyAead = AndroidKeystoreKmsClient().getAead(masterKeyUri)
            TinkProtoKeysetFormat.serializeEncryptedKeyset(keysetHandle, masterKeyAead, ByteArray(0))
        } catch (exception: Exception) {
            throw KeyStoreException("the master key $masterKeyUri exists but is unusable", exception)
        }
    }
}
