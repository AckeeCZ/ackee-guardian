package io.github.ackeecz.guardian.core.internal.junit.rule

import android.security.keystore.KeyGenParameterSpec
import io.github.ackeecz.guardian.core.internal.MasterKeyAliasCache
import io.github.ackeecz.guardian.core.internal.clearFixture
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.rules.ExternalResource
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.security.Key
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyPairGeneratorSpi
import java.security.KeyStore
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.cert.X509Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.KeyGenerator
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey

public class AndroidFakeKeyStoreRule : ExternalResource() {

    override fun before() {
        // Robolectric keeps static state between tests, while the fake KeyStore is wiped, so a cached alias
        // would point to a missing key. Below API 31, an uncached master key is checked again after a delay.
        // Never drive Guardian with a test dispatcher outside runTest there, unless the master key is already
        // cached, because nothing advances the test scheduler and the delay hangs the test.
        MasterKeyAliasCache.clearFixture()
        AndroidKeyStoreProvider.setUp()
    }

    override fun after() {
        AndroidKeyStoreProvider.tearDown()
        MasterKeyAliasCache.clearFixture()
    }

    /**
     * Returns all key generations for the [alias] during this test execution
     */
    public fun getKeyHistory(alias: String): List<KeyStore.Entry> {
        return AndroidKeyStoreProvider.getKeyHistory(alias)
    }

    /**
     * Scripts the results of the next [KeyStore.getKey] calls, one result per call. A failure makes
     * the call throw its exception. Once the script is used up, calls fall back to [forceGetKey] if set,
     * or to the stored keys otherwise.
     */
    public fun scriptGetKey(results: List<Result<Key?>>) {
        AndroidKeyStoreProvider.faultInjection.getKey.script(results)
    }

    /**
     * Forces the result of every [KeyStore.getKey] call that [scriptGetKey] does not cover.
     */
    public fun forceGetKey(result: Result<Key?>) {
        AndroidKeyStoreProvider.faultInjection.getKey.force(result)
    }

    /**
     * Scripts the results of the next [KeyStore.containsAlias] calls, one result per call. A failure
     * makes the call throw its exception. Once the script is used up, calls fall back to
     * [forceContainsAlias] if set, or to the stored keys otherwise.
     */
    public fun scriptContainsAlias(results: List<Result<Boolean>>) {
        AndroidKeyStoreProvider.faultInjection.containsAlias.script(results)
    }

    /**
     * Forces the result of every [KeyStore.containsAlias] call that [scriptContainsAlias] does not cover.
     */
    public fun forceContainsAlias(result: Result<Boolean>) {
        AndroidKeyStoreProvider.faultInjection.containsAlias.force(result)
    }

    /**
     * Returns how many times [method] was called on the fake KeyStore during this test execution
     */
    public fun getCallCount(method: FakeKeyStoreMethod): Int {
        return AndroidKeyStoreProvider.faultInjection.getCallCount(method)
    }
}

/**
 * Fake KeyStore methods whose calls [AndroidFakeKeyStoreRule.getCallCount] counts
 */
public enum class FakeKeyStoreMethod {

    /**
     * Both overloads of [KeyStore.load]
     */
    LOAD,
    GET_KEY,
    CONTAINS_ALIAS,
}

private class AndroidKeyStoreProvider private constructor() : Provider(NAME, 1.0, "") {

    init {
        put("KeyStore.AndroidKeyStore", AndroidKeyStore::class.java.name)
        put("KeyGenerator.AES", AesKeyGenerator::class.java.name)
        put("KeyPairGenerator.EC", ECKeyPairGenerator::class.java.name)
    }

    class AndroidKeyStore : KeyStoreSpi() {

        override fun engineIsKeyEntry(alias: String?): Boolean = wrapped.isKeyEntry(alias)

        override fun engineIsCertificateEntry(alias: String?): Boolean = wrapped.isCertificateEntry(alias)

        override fun engineGetCertificate(
            alias: String,
        ): Certificate? = (keyStorage.get(alias) as? KeyStore.PrivateKeyEntry)?.certificate

        override fun engineGetCreationDate(alias: String): Date? = keyStorage.getCreationDate(alias)

        override fun engineDeleteEntry(alias: String) {
            keyStorage.remove(alias)
        }

        override fun engineSetKeyEntry(
            alias: String?,
            key: Key?,
            password: CharArray?,
            chain: Array<out Certificate>?,
        ) {
            wrapped.setKeyEntry(alias, key, password, chain)
        }

        override fun engineSetKeyEntry(
            alias: String?,
            key: ByteArray?,
            chain: Array<out Certificate>?,
        ) {
            wrapped.setKeyEntry(alias, key, chain)
        }

        override fun engineStore(
            stream: OutputStream?,
            password: CharArray?,
        ) {
            wrapped.store(stream, password)
        }

        override fun engineSize(): Int = wrapped.size()

        override fun engineAliases(): Enumeration<String> = Collections.enumeration(keyStorage.keyAliases)

        override fun engineContainsAlias(alias: String?): Boolean = faultInjection.containsAlias.call {
            keyStorage.keyAliases.contains(alias)
        }

        override fun engineLoad(
            stream: InputStream?,
            password: CharArray?,
        ) {
            faultInjection.load.call { wrapped.load(stream, password) }
        }

        override fun engineGetCertificateChain(
            alias: String,
        ): Array<Certificate>? = (keyStorage.get(alias) as? KeyStore.PrivateKeyEntry)?.certificateChain

        override fun engineSetCertificateEntry(
            alias: String?,
            cert: Certificate?,
        ) {
            wrapped.setCertificateEntry(alias, cert)
        }

        override fun engineGetCertificateAlias(
            cert: Certificate,
        ): String? = keyStorage.keyAliases.firstOrNull { alias ->
            (keyStorage.get(alias) as? KeyStore.PrivateKeyEntry)?.certificate == cert
        }

        override fun engineGetKey(
            alias: String,
            password: CharArray?,
        ): Key? = faultInjection.getKey.call { (keyStorage.get(alias) as? KeyStore.SecretKeyEntry)?.secretKey }

        override fun engineGetEntry(
            p0: String,
            p1: KeyStore.ProtectionParameter?,
        ): KeyStore.Entry? = keyStorage.get(p0)

        override fun engineSetEntry(
            p0: String,
            p1: KeyStore.Entry,
            p2: KeyStore.ProtectionParameter?,
        ) {
            keyStorage.set(p0, p1)
        }

        override fun engineLoad(p0: KeyStore.LoadStoreParameter?) {
            faultInjection.load.call { wrapped.load(p0) }
        }

        override fun engineStore(p0: KeyStore.LoadStoreParameter?) {
            wrapped.store(p0)
        }

        override fun engineEntryInstanceOf(
            p0: String?,
            p1: Class<out KeyStore.Entry>?,
        ): Boolean = wrapped.entryInstanceOf(p0, p1)

        internal companion object {

            private val wrapped = KeyStore.getInstance("JKS")
        }
    }

    class AesKeyGenerator : KeyGeneratorSpi() {

        private val wrapped = KeyGenerator.getInstance("AES")
        private var lastSpec: KeyGenParameterSpec? = null

        override fun engineInit(random: SecureRandom?) {
            wrapped.init(random)
        }

        override fun engineInit(params: AlgorithmParameterSpec?, random: SecureRandom?) {
            wrapped.init(random).also {
                lastSpec = params as KeyGenParameterSpec
            }
        }

        override fun engineInit(keysize: Int, random: SecureRandom?) {
            wrapped.init(keysize, random)
        }

        override fun engineGenerateKey(): SecretKey = wrapped.generateKey().also {
            keyStorage.set(lastSpec!!.keystoreAlias, KeyStore.SecretKeyEntry(it))
        }
    }

    class ECKeyPairGenerator : KeyPairGeneratorSpi() {

        private val wrapped = KeyPairGenerator.getInstance("EC")

        private var lastSpec: KeyGenParameterSpec? = null

        override fun generateKeyPair(): KeyPair = wrapped.generateKeyPair().also { keyPair ->
            keyStorage.set(
                alias = lastSpec!!.keystoreAlias,
                entry = KeyStore.PrivateKeyEntry(
                    keyPair.private,
                    arrayOf(keyPair.toCertificate()),
                ),
            )
        }

        @Suppress("MagicNumber")
        private fun KeyPair.toCertificate(): X509Certificate? {
            val from = Date()
            val to = Date(from.time + 365L * 1000L * 24L * 60L * 60L)

            val serialNumber = BigInteger(64, SecureRandom())
            val owner = X500Name("cn=Unknown")

            val sigGen = JcaContentSignerBuilder("SHA256withECDSA").build(private)

            val holder = X509v3CertificateBuilder(
                owner,
                serialNumber,
                from,
                to,
                owner,
                SubjectPublicKeyInfo.getInstance(public.encoded)
            ).build(sigGen)

            return JcaX509CertificateConverter().getCertificate(holder)
        }

        override fun initialize(p0: Int, p1: SecureRandom?): Unit = Unit

        override fun initialize(p0: AlgorithmParameterSpec?, p1: SecureRandom?) {
            lastSpec = p0 as KeyGenParameterSpec
        }
    }

    companion object {

        private const val NAME = "AndroidKeyStore"
        private var keyStorage = KeyStorage()
        var faultInjection = FaultInjection()
            private set

        fun setUp() {
            Security.addProvider(AndroidKeyStoreProvider())
        }

        fun tearDown() {
            keyStorage = KeyStorage()
            faultInjection = FaultInjection()
            Security.removeProvider(NAME)
        }

        fun getKeyHistory(alias: String) = keyStorage.getKeyHistory(alias)
    }
}

private class KeyStorage {

    private val aliasToKeyMap = mutableMapOf<String, KeyStore.Entry>()
    private val aliasToCreationDateMap = mutableMapOf<String, Date>()

    val keyAliases get() = aliasToKeyMap.keys

    /**
     * Tracks history of all key generations for a specific key alias
     */
    private val aliasToKeyHistoryMap = mutableMapOf<String, List<KeyStore.Entry>>()

    fun get(alias: String) = aliasToKeyMap[alias]

    fun getCreationDate(alias: String) = aliasToCreationDateMap[alias]

    fun set(alias: String, entry: KeyStore.Entry) {
        aliasToKeyMap[alias] = entry
        aliasToCreationDateMap[alias] = Date()
        aliasToKeyHistoryMap[alias] = aliasToKeyHistoryMap[alias].orEmpty() + entry
    }

    fun remove(alias: String) {
        aliasToKeyMap.remove(alias)
        aliasToCreationDateMap.remove(alias)
    }

    fun getKeyHistory(alias: String) = aliasToKeyHistoryMap[alias].orEmpty()
}

private class FaultInjection {

    val load = InjectableCall<Unit>()
    val getKey = InjectableCall<Key?>()
    val containsAlias = InjectableCall<Boolean>()

    fun getCallCount(method: FakeKeyStoreMethod): Int = when (method) {
        FakeKeyStoreMethod.LOAD -> load.callCount
        FakeKeyStoreMethod.GET_KEY -> getKey.callCount
        FakeKeyStoreMethod.CONTAINS_ALIAS -> containsAlias.callCount
    }
}

/**
 * Counts the calls of one KeyStore method and replaces its real result with scripted or forced ones
 */
private class InjectableCall<T> {

    private val scriptedResults = ConcurrentLinkedQueue<Result<T>>()

    @Volatile
    private var forcedResult: Result<T>? = null

    private val callCounter = AtomicInteger()

    val callCount: Int get() = callCounter.get()

    fun script(results: List<Result<T>>) {
        scriptedResults.addAll(results)
    }

    fun force(result: Result<T>) {
        forcedResult = result
    }

    fun call(realCall: () -> T): T {
        callCounter.incrementAndGet()
        val injectedResult = scriptedResults.poll() ?: forcedResult ?: return realCall()
        return injectedResult.getOrThrow()
    }
}
