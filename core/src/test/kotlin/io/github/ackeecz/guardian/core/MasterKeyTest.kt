package io.github.ackeecz.guardian.core

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.github.ackeecz.guardian.core.internal.AndroidTestWithKeyStore
import io.github.ackeecz.guardian.core.internal.junit.rule.CoroutineRule
import io.github.ackeecz.guardian.core.internal.junit.rule.FakeKeyStoreMethod
import io.github.ackeecz.guardian.core.keystore.android.ANDROID_KEY_STORE_ID
import io.github.ackeecz.guardian.core.keystore.android.AndroidKeyStoreSemaphore
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.robolectric.annotation.Config
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.reflect.KClass

private const val DEFAULT_MASTER_KEY_ALIAS = "_androidx_security_master_key_"
private const val MASTER_KEY_SIZE = 256

internal class MasterKeyTest : AndroidTestWithKeyStore() {

    @get:Rule
    val coroutineRule: CoroutineRule = CoroutineRule()

    private lateinit var masterKeyProvider: MasterKey.Provider

    @Before
    fun setUp() {
        masterKeyProvider = MasterKey.Provider(defaultDispatcher = coroutineRule.testDispatcher)
    }

    @Test
    fun `create safe default KenGenParameterSpecBuilder for master key with custom alias`() {
        val expectedKeyAlias = "key alias"

        val builder = MasterKey.createSafeDefaultSpecBuilder(expectedKeyAlias)

        builder.assertSafeDefaultSpecBuilder(expectedKeyAlias = expectedKeyAlias)
    }

    private fun KeyGenParameterSpec.Builder.assertSafeDefaultSpecBuilder(expectedKeyAlias: String) {
        with(build()) {
            keystoreAlias shouldBe expectedKeyAlias
            purposes shouldBe (KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            blockModes.shouldHaveSize(1).first() shouldBe KeyProperties.BLOCK_MODE_GCM
            encryptionPaddings.shouldHaveSize(1).first() shouldBe KeyProperties.ENCRYPTION_PADDING_NONE
            keySize shouldBe MASTER_KEY_SIZE
        }
    }

    @Test
    fun `create safe default KenGenParameterSpecBuilder for master key with default alias`() {
        val builder = MasterKey.createSafeDefaultSpecBuilder()

        builder.assertSafeDefaultSpecBuilder(expectedKeyAlias = DEFAULT_MASTER_KEY_ALIAS)
    }

    @Test
    fun `validate key size`() = runTest {
        listOf(
            128 to IllegalArgumentException::class,
            192 to IllegalArgumentException::class,
            256 to null,
        ).forAll { (keySize, expectedExceptionClass) ->
            val spec = MasterKey.createSafeDefaultSpecBuilder().setKeySize(keySize).build()

            validateAndAssert(spec, expectedExceptionClass)
        }
    }

    private suspend fun validateAndAssert(
        spec: KeyGenParameterSpec,
        expectedExceptionClass: KClass<IllegalArgumentException>?,
    ) {
        val result = runCatching { getOrCreateMasterKey(spec) }

        result.exceptionOrNull()?.javaClass?.kotlin shouldBe expectedExceptionClass
    }

    private suspend fun getOrCreateMasterKey(
        spec: KeyGenParameterSpec = MasterKey.createSafeDefaultSpecBuilder().build(),
    ): MasterKey {
        return masterKeyProvider.getOrCreate(spec, AndroidKeyStoreSemaphore)
    }

    @Test
    fun `validate block modes`() = runTest {
        listOf(
            arrayOf(KeyProperties.BLOCK_MODE_CBC) to IllegalArgumentException::class,
            arrayOf(KeyProperties.BLOCK_MODE_CTR) to IllegalArgumentException::class,
            arrayOf(KeyProperties.BLOCK_MODE_ECB) to IllegalArgumentException::class,
            arrayOf(KeyProperties.BLOCK_MODE_GCM, KeyProperties.BLOCK_MODE_CBC) to IllegalArgumentException::class,
            arrayOf(KeyProperties.BLOCK_MODE_GCM) to null,
        ).forAll { (blockModes, expectedExceptionClass) ->
            val spec = MasterKey.createSafeDefaultSpecBuilder().setBlockModes(*blockModes).build()

            validateAndAssert(spec, expectedExceptionClass)
        }
    }

    @Test
    fun `validate key purposes`() = runTest {
        listOf(
            KeyProperties.PURPOSE_AGREE_KEY to IllegalArgumentException::class,
            KeyProperties.PURPOSE_WRAP_KEY to IllegalArgumentException::class,
            KeyProperties.PURPOSE_ATTEST_KEY to IllegalArgumentException::class,
            KeyProperties.PURPOSE_VERIFY to IllegalArgumentException::class,
            KeyProperties.PURPOSE_SIGN to IllegalArgumentException::class,
            KeyProperties.PURPOSE_ENCRYPT to IllegalArgumentException::class,
            KeyProperties.PURPOSE_DECRYPT to IllegalArgumentException::class,
            (KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT or KeyProperties.PURPOSE_AGREE_KEY) to IllegalArgumentException::class,
            (KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT) to null,
        ).forAll { (keyPurposes, expectedExceptionClass) ->
            val spec = KeyGenParameterSpec.Builder("key alias", keyPurposes)
                .applySafeDefaultSpec()
                .build()

            val result = runCatching { getOrCreateMasterKey(spec) }

            val actualException = result.exceptionOrNull()
            actualException?.javaClass?.kotlin shouldBe expectedExceptionClass
            // This ensures that validation fails correctly on purposes and not something else, because
            // we can't just get safe default spec builder and modify it as for other validation tests,
            // because key purposes need to be passed in the constructor of the builder.
            if (actualException?.message != null) {
                actualException.message
                    .shouldNotBeNull()
                    .shouldContain("PURPOSE_ENCRYPT or PURPOSE_DECRYPT")
            }
        }
    }

    private fun KeyGenParameterSpec.Builder.applySafeDefaultSpec(): KeyGenParameterSpec.Builder {
        val defaultSpec = MasterKey.createSafeDefaultSpecBuilder().build()
        return setBlockModes(*defaultSpec.blockModes)
            .setEncryptionPaddings(*defaultSpec.encryptionPaddings)
            .setKeySize(defaultSpec.keySize)
    }

    @Test
    fun `validate encryption paddings`() = runTest {
        listOf(
            arrayOf(KeyProperties.ENCRYPTION_PADDING_PKCS7) to IllegalArgumentException::class,
            arrayOf(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP) to IllegalArgumentException::class,
            arrayOf(KeyProperties.ENCRYPTION_PADDING_RSA_PKCS1) to IllegalArgumentException::class,
            arrayOf(KeyProperties.ENCRYPTION_PADDING_PKCS7, KeyProperties.ENCRYPTION_PADDING_RSA_OAEP) to IllegalArgumentException::class,
            arrayOf(KeyProperties.ENCRYPTION_PADDING_NONE) to null,
        ).forAll { (encryptionPaddings, expectedExceptionClass) ->
            val spec = MasterKey.createSafeDefaultSpecBuilder().setEncryptionPaddings(*encryptionPaddings).build()

            validateAndAssert(spec, expectedExceptionClass)
        }
    }

    @Test
    fun `validate user authentication`() = runTest {
        data class Params(val userAuthRequired: Boolean, val validityDurationSeconds: Int)

        listOf(
            Params(userAuthRequired = false, validityDurationSeconds = 1) to null,
            Params(userAuthRequired = false, validityDurationSeconds = 0) to null,
            Params(userAuthRequired = true, validityDurationSeconds = 1) to null,
            Params(userAuthRequired = true, validityDurationSeconds = 0) to IllegalArgumentException::class,
        ).forAll { (params, expectedExceptionClass) ->
            val spec = MasterKey.createSafeDefaultSpecBuilder()
                .setUserAuthenticationRequired(params.userAuthRequired)
                .setUserAuthenticationParameters(params.validityDurationSeconds, KeyProperties.AUTH_BIOMETRIC_STRONG)
                .build()

            validateAndAssert(spec, expectedExceptionClass)
        }
    }

    @Test
    fun `generate correct key`() = runTest {
        val expectedKeyAlias = "key alias"

        getOrCreateMasterKey(MasterKey.createSafeDefaultSpecBuilder(expectedKeyAlias).build())

        loadAndroidKeyStore().getMasterKey(expectedKeyAlias).algorithm shouldBe "AES"
    }

    private fun loadAndroidKeyStore(): KeyStore {
        return KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    }

    private fun KeyStore.getMasterKey(alias: String): SecretKey {
        return getEntry(alias, null)
            .shouldBeInstanceOf<KeyStore.SecretKeyEntry>()
            .secretKey
    }

    @Test
    fun `do not generate new key if key already exist`() = runTest {
        val keyAlias = DEFAULT_MASTER_KEY_ALIAS
        val keyStore = loadAndroidKeyStore()
        generateKeyInFakeKeyStore()
        val firstKey = keyStore.getMasterKey(keyAlias)

        getOrCreateMasterKey()

        keyStore.getMasterKey(keyAlias) shouldBe firstKey
        fakeKeyStoreRule.getKeyHistory(keyAlias) shouldHaveSize 1
    }

    @Test
    fun `synchronize key generation`() = runTest {
        assertSynchronizedKeyGeneration()
    }

    private suspend fun TestScope.assertSynchronizedKeyGeneration() {
        repeat(100) { keyAliasIndex ->
            val keyAlias = "key_alias_$keyAliasIndex"
            val spec = MasterKey.createSafeDefaultSpecBuilder(keyAlias).build()
            (1..8).map {
                launch(Dispatchers.Default) {
                    // UnconfinedTestDispatcher owns no thread and does not serialize the calls. It runs each
                    // call right away on the Dispatchers.Default thread that entered withContext, so the
                    // calls stay concurrent. It only makes the re-check delay below API 31 run in virtual
                    // time of the shared testScheduler. Removing keyMutex makes this test fail with 8 keys.
                    withContext(UnconfinedTestDispatcher(testScheduler)) { getOrCreateMasterKey(spec) }
                }
            }.joinAll()
            fakeKeyStoreRule.getKeyHistory(keyAlias) shouldHaveSize 1
        }
    }

    @Test
    fun `get correct master key`() = runTest {
        val expectedKeyAlias = "key alias"

        val actual = getOrCreateMasterKey(MasterKey.createSafeDefaultSpecBuilder(expectedKeyAlias).build())

        actual.alias shouldBe expectedKeyAlias
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
    fun `use fake KeyStore provider on API 31+`() = runTest {
        loadAndroidKeyStore().containsAlias(DEFAULT_MASTER_KEY_ALIAS)

        fakeKeyStoreRule.getCallCount(FakeKeyStoreMethod.CONTAINS_ALIAS) shouldBe 1
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
    fun `throw existence unknown exception and keep existing key when getKey fails on API 31+`() = runTest {
        generateKeyInFakeKeyStore()
        val cause = UnrecoverableKeyException("injected")
        fakeKeyStoreRule.scriptGetKey(listOf(Result.failure(cause)))

        val exception = shouldThrow<MasterKeyExistenceUnknownException> { getOrCreateMasterKey() }

        exception.shouldBeInstanceOf<KeyStoreException>()
        exception.cause shouldBeSameInstanceAs cause
        fakeKeyStoreRule.getKeyHistory(DEFAULT_MASTER_KEY_ALIAS) shouldHaveSize 1
    }

    private fun generateKeyInFakeKeyStore() {
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE_ID)
            .apply { init(MasterKey.createSafeDefaultSpecBuilder().build()) }
            .generateKey()
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
    fun `rethrow cancellation without generating key when getKey is cancelled on API 31+`() = runTest {
        val cancellation = CancellationException("injected")
        fakeKeyStoreRule.scriptGetKey(listOf(Result.failure(cancellation)))

        val exception = shouldThrow<CancellationException> { getOrCreateMasterKey() }

        exception shouldBeSameInstanceAs cancellation
        fakeKeyStoreRule.getKeyHistory(DEFAULT_MASTER_KEY_ALIAS).shouldBeEmpty()
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
    fun `generate exactly one key when key is missing on API 31+`() = runTest {
        getOrCreateMasterKey()

        fakeKeyStoreRule.getKeyHistory(DEFAULT_MASTER_KEY_ALIAS) shouldHaveSize 1
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
    fun `decide on key existence with getKey and not containsAlias on API 31+`() = runTest {
        generateKeyInFakeKeyStore()
        fakeKeyStoreRule.forceContainsAlias(Result.success(false))

        getOrCreateMasterKey()

        fakeKeyStoreRule.getKeyHistory(DEFAULT_MASTER_KEY_ALIAS) shouldHaveSize 1
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
    fun `synchronize key generation on API 31+`() = runTest {
        assertSynchronizedKeyGeneration()
    }

    @Test
    fun `check again after 500 ms without holding a permit and keep key found by re-check below API 31`() = runTest {
        val keyStoreSemaphore = Semaphore(permits = 1)
        fakeKeyStoreRule.scriptContainsAlias(listOf(Result.success(false), Result.success(true)))

        launch { masterKeyProvider.getOrCreate(MasterKey.createSafeDefaultSpecBuilder().build(), keyStoreSemaphore) }
        runCurrent()

        fakeKeyStoreRule.getCallCount(FakeKeyStoreMethod.CONTAINS_ALIAS) shouldBe 1
        keyStoreSemaphore.tryAcquire() shouldBe true
        keyStoreSemaphore.release()
        advanceTimeBy(499)
        fakeKeyStoreRule.getCallCount(FakeKeyStoreMethod.CONTAINS_ALIAS) shouldBe 1
        advanceTimeBy(1)
        runCurrent()
        fakeKeyStoreRule.getCallCount(FakeKeyStoreMethod.CONTAINS_ALIAS) shouldBe 2
        advanceUntilIdle()
        fakeKeyStoreRule.getKeyHistory(DEFAULT_MASTER_KEY_ALIAS).shouldBeEmpty()
    }

    @Test
    fun `generate exactly one key when both checks miss the key below API 31`() = runTest {
        getOrCreateMasterKey()

        fakeKeyStoreRule.getCallCount(FakeKeyStoreMethod.CONTAINS_ALIAS) shouldBe 2
        fakeKeyStoreRule.getKeyHistory(DEFAULT_MASTER_KEY_ALIAS) shouldHaveSize 1
    }

    @Test
    fun `throw existence unknown exception when first check fails below API 31`() = runTest {
        assertExistenceUnknownWhenContainsAliasFails(precedingResults = emptyList())
    }

    private suspend fun assertExistenceUnknownWhenContainsAliasFails(precedingResults: List<Result<Boolean>>) {
        val cause = ProviderException("injected")
        fakeKeyStoreRule.scriptContainsAlias(precedingResults + Result.failure(cause))

        val exception = shouldThrow<MasterKeyExistenceUnknownException> { getOrCreateMasterKey() }

        exception.cause shouldBeSameInstanceAs cause
        fakeKeyStoreRule.getKeyHistory(DEFAULT_MASTER_KEY_ALIAS).shouldBeEmpty()
    }

    @Test
    fun `throw existence unknown exception when re-check fails below API 31`() = runTest {
        assertExistenceUnknownWhenContainsAliasFails(precedingResults = listOf(Result.success(false)))
    }

    @Test
    fun `rethrow cancellation without generating or caching key when cancelled during re-check wait below API 31`() = runTest {
        var result: Result<MasterKey>? = null
        val job = launch { result = runCatching { getOrCreateMasterKey() } }
        runCurrent()

        job.cancel()
        advanceUntilIdle()

        result.shouldNotBeNull().exceptionOrNull().shouldBeInstanceOf<CancellationException>()
        fakeKeyStoreRule.getKeyHistory(DEFAULT_MASTER_KEY_ALIAS).shouldBeEmpty()
        fakeKeyStoreRule.getCallCount(FakeKeyStoreMethod.CONTAINS_ALIAS) shouldBe 1

        getOrCreateMasterKey()

        fakeKeyStoreRule.getCallCount(FakeKeyStoreMethod.CONTAINS_ALIAS) shouldBe 3
        fakeKeyStoreRule.getKeyHistory(DEFAULT_MASTER_KEY_ALIAS) shouldHaveSize 1
    }

    @Test
    fun `make no KeyStore call for cached master key below API 31`() = runTest {
        assertNoKeyStoreCallForCachedMasterKey()
    }

    private suspend fun assertNoKeyStoreCallForCachedMasterKey() {
        getOrCreateMasterKey()
        val callCounts = FakeKeyStoreMethod.entries.map { fakeKeyStoreRule.getCallCount(it) }

        getOrCreateMasterKey()

        FakeKeyStoreMethod.entries.map { fakeKeyStoreRule.getCallCount(it) } shouldBe callCounts
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
    fun `make no KeyStore call for cached master key on API 31+`() = runTest {
        assertNoKeyStoreCallForCachedMasterKey()
    }

    @Test
    fun `check KeyStore again after failed check`() = runTest {
        fakeKeyStoreRule.scriptContainsAlias(listOf(Result.failure(ProviderException("injected"))))
        shouldThrow<MasterKeyExistenceUnknownException> { getOrCreateMasterKey() }

        getOrCreateMasterKey()

        fakeKeyStoreRule.getCallCount(FakeKeyStoreMethod.CONTAINS_ALIAS) shouldBe 3
        fakeKeyStoreRule.getKeyHistory(DEFAULT_MASTER_KEY_ALIAS) shouldHaveSize 1
    }
}
