package io.github.ackeecz.guardian.core

import android.os.Binder
import android.os.Build
import android.os.DeadObjectException
import android.os.IInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowServiceManager
import java.lang.reflect.Proxy
import java.security.KeyStore
import java.security.KeyStoreSpi
import java.security.Security
import java.security.UnrecoverableKeyException

private const val ALIAS = "MASTER_KEY"

/**
 * Characterization test: runs the REAL AOSP `AndroidKeyStoreSpi` / `KeyStore2` / legacy `KeyStore`
 * bytecode from Robolectric's android-all jars. Only the keystore daemon's binder is faked, so every
 * line between `java.security.KeyStore.containsAlias` and the binder call is the platform's own code.
 */
@RunWith(AndroidJUnit4::class)
internal class AospKeyStoreSpiBehaviourTest {

    private var keystore2GetKeyEntry: () -> Any? = { error("not set") }
    private var legacyExist: () -> Int = { error("not set") }

    // ---------------------------------------------------------------- keystore2 (Android 12+)

    @Test
    @Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE, Build.VERSION_CODES.VANILLA_ICE_CREAM, 36])
    fun `keystore2 - containsAlias is false and getKey throws for every error except KEY_NOT_FOUND`() {
        val keyStore = keystore2KeyStore()
        val responseCodes = responseCodes()
        val keyNotFound = responseCodes.getValue("KEY_NOT_FOUND")
        val injected = responseCodes.filterValues { it != keyNotFound } + ("KeyMint INVALID_ARGUMENT" to -38)

        injected.forEach { (name, code) ->
            keystore2GetKeyEntry = { throw serviceSpecificException(code, "injected $name") }

            val containsAlias = keyStore.containsAlias(ALIAS)
            val getKey = runCatching { keyStore.getKey(ALIAS, null) }
            report("ServiceSpecificException($name=$code)", containsAlias, getKey)

            withClue(name) {
                containsAlias shouldBe false
                getKey.exceptionOrNull()?.javaClass shouldBe UnrecoverableKeyException::class.java
            }
        }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE, Build.VERSION_CODES.VANILLA_ICE_CREAM, 36])
    fun `keystore2 - containsAlias is false when the keystore daemon binder is dead twice`() {
        val keyStore = keystore2KeyStore()
        var calls = 0
        keystore2GetKeyEntry = {
            calls++
            throw DeadObjectException("injected: keystore2 died")
        }

        val containsAlias = keyStore.containsAlias(ALIAS)
        val callsForContainsAlias = calls
        val getKey = runCatching { keyStore.getKey(ALIAS, null) }
        report("DeadObjectException (binder calls per check: $callsForContainsAlias)", containsAlias, getKey)

        containsAlias shouldBe false
        callsForContainsAlias shouldBe 2
        shouldThrow<UnrecoverableKeyException> { getKey.getOrThrow() }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE, Build.VERSION_CODES.VANILLA_ICE_CREAM, 36])
    fun `keystore2 - control - KEY_NOT_FOUND gives false and null`() {
        val keyStore = keystore2KeyStore()
        keystore2GetKeyEntry = { throw serviceSpecificException(responseCodes().getValue("KEY_NOT_FOUND"), "") }

        val containsAlias = keyStore.containsAlias(ALIAS)
        val getKey = runCatching { keyStore.getKey(ALIAS, null) }
        report("ServiceSpecificException(KEY_NOT_FOUND) [control]", containsAlias, getKey)

        containsAlias shouldBe false
        getKey.getOrThrow().shouldBeNull()
    }

    private fun keystore2KeyStore(): KeyStore {
        val serviceClass = Class.forName("android.system.keystore2.IKeystoreService")
        registerFakeService("android.system.keystore2.IKeystoreService/default", serviceClass) { name ->
            when (name) {
                "getKeyEntry" -> keystore2GetKeyEntry()
                else -> throw UnsupportedOperationException(name)
            }
        }
        return realAndroidKeyStore("android.security.keystore2.AndroidKeyStoreSpi")
    }

    private fun responseCodes(): Map<String, Int> {
        return Class.forName("android.system.keystore2.ResponseCode").fields
            .filter { it.type == Int::class.javaPrimitiveType }
            .associate { it.name to it.getInt(null) }
    }

    // ---------------------------------------------------------------- legacy keystore (Android 9-11)

    @Test
    @Config(sdk = [Build.VERSION_CODES.P, Build.VERSION_CODES.R])
    fun `legacy - containsAlias is false AND getKey is null when the keystore daemon binder is dead`() {
        val keyStore = legacyKeyStore()
        legacyExist = { throw DeadObjectException("injected: keystore died") }

        val containsAlias = keyStore.containsAlias(ALIAS)
        val getKey = runCatching { keyStore.getKey(ALIAS, null) }
        report("DeadObjectException", containsAlias, getKey)

        containsAlias shouldBe false
        getKey.getOrThrow().shouldBeNull()
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.P, Build.VERSION_CODES.R])
    fun `legacy - containsAlias is false AND getKey is null for a SYSTEM_ERROR result`() {
        val keyStore = legacyKeyStore()
        legacyExist = { 4 } // KeyStore.SYSTEM_ERROR

        val containsAlias = keyStore.containsAlias(ALIAS)
        val getKey = runCatching { keyStore.getKey(ALIAS, null) }
        report("exist() = SYSTEM_ERROR(4)", containsAlias, getKey)

        containsAlias shouldBe false
        getKey.getOrThrow().shouldBeNull()
    }

    private fun legacyKeyStore(): KeyStore {
        // Android 10-11: android.security.keystore.IKeystoreService, Android 9: android.security.IKeystoreService
        val serviceClass = runCatching { Class.forName("android.security.keystore.IKeystoreService") }
            .getOrElse { Class.forName("android.security.IKeystoreService") }
        registerFakeService("android.security.keystore", serviceClass) { name ->
            when (name) {
                "exist" -> legacyExist()
                else -> throw UnsupportedOperationException(name)
            }
        }
        return realAndroidKeyStore("android.security.keystore.AndroidKeyStoreSpi")
    }

    // ---------------------------------------------------------------- helpers

    private fun registerFakeService(name: String, serviceClass: Class<*>, handler: (String) -> Any?) {
        val binder = Binder()
        lateinit var service: Any
        service = Proxy.newProxyInstance(serviceClass.classLoader, arrayOf(serviceClass)) { _, method, args ->
            when (method.name) {
                "asBinder" -> binder
                "toString" -> "FakeKeystoreDaemon"
                "hashCode" -> System.identityHashCode(service)
                "equals" -> service === args?.firstOrNull()
                else -> handler(method.name)
            }
        }
        ShadowServiceManager.addBinderService(name, serviceClass.asSubclass(IInterface::class.java), service as IInterface)
    }

    private fun realAndroidKeyStore(spiClassName: String): KeyStore {
        val spi = Class.forName(spiClassName).getDeclaredConstructor().newInstance() as KeyStoreSpi
        return object : KeyStore(spi, Security.getProviders().first(), "AndroidKeyStore") {}.apply { load(null) }
    }

    private fun report(injected: String, containsAlias: Boolean, getKey: Result<Any?>) {
        val getKeyText = getKey.fold(
            onSuccess = { "returns $it" },
            onFailure = { "throws ${it::class.simpleName}(cause=${it.cause?.let { c -> c::class.simpleName + ": " + c.message }})" },
        )
        println("PROOF sdk=${Build.VERSION.SDK_INT} | $injected | containsAlias=$containsAlias | getKey $getKeyText")
    }
}

/** `android.os.ServiceSpecificException` is hidden from the SDK stubs, but exists at runtime. */
private fun serviceSpecificException(errorCode: Int, message: String): RuntimeException {
    return Class.forName("android.os.ServiceSpecificException")
        .getConstructor(Int::class.javaPrimitiveType, String::class.java)
        .newInstance(errorCode, message) as RuntimeException
}
