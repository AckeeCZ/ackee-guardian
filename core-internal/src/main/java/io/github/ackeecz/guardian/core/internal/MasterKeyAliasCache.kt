package io.github.ackeecz.guardian.core.internal

import androidx.annotation.VisibleForTesting
import java.util.concurrent.ConcurrentHashMap

/**
 * Aliases of master keys that were confirmed to exist in the Android KeyStore, or were generated, during
 * the lifetime of this process. A cached alias needs no further KeyStore existence check.
 */
public object MasterKeyAliasCache {

    private val aliases: MutableSet<String> = ConcurrentHashMap.newKeySet()

    public operator fun contains(alias: String): Boolean = alias in aliases

    public fun add(alias: String) {
        aliases.add(alias)
    }

    @VisibleForTesting
    internal fun clear() {
        aliases.clear()
    }
}
