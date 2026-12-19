package io.github.ackeecz.guardian.core.internal

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.test.core.app.ApplicationProvider
import com.google.crypto.tink.Aead
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import com.google.crypto.tink.subtle.Hex
import io.github.ackeecz.guardian.core.internal.junit.rule.CoroutineRule
import io.github.ackeecz.guardian.core.internal.junit.rule.FakeKeyStoreMethod
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.robolectric.annotation.Config
import java.io.IOException
import java.security.InvalidKeyException
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.KeyGenerator

private const val MASTER_KEY_ALIAS = "master_key"
private const val MASTER_KEY_URI = "android-keystore://$MASTER_KEY_ALIAS"
private const val PREFS_NAME = "keyset_prefs"
private const val KEYSET_NAME = "keyset"
private const val AEAD_KEY_TEMPLATE = "AES256_GCM"

private val PLAINTEXT = "plaintext".toByteArray()
private val ASSOCIATED_DATA = "associated data".toByteArray()

@Config(shadows = [ShadowSharedPreferencesEditor::class])
internal class TinkPrimitiveProviderTest : AndroidTestWithKeyStore() {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val prefs: SharedPreferences get() = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val keyStoreSemaphore = Semaphore(permits = 1)

    // UnconfinedTestDispatcher runs keyset creation on the calling thread, so concurrent calls from
    // Dispatchers.Default stay concurrent. StandardTestDispatcher would run them one by one on the test thread
    // and hide a missing lock in KeysetCreator.
    @get:Rule
    val coroutineRule: CoroutineRule = CoroutineRule(UnconfinedTestDispatcher())

    @Before
    fun setUp() {
        AeadConfig.register()
        ShadowSharedPreferencesEditor.reset()
        TinkPrimitiveProvider.keysetCreator = KeysetCreator(ioDispatcher = coroutineRule.testDispatcher)
    }

    @After
    fun tearDown() {
        TinkPrimitiveProvider.clear()
        ShadowSharedPreferencesEditor.reset()
    }

    private fun createParams(): TinkPrimitiveProvider.Params {
        return TinkPrimitiveProvider.Params(
            context = context,
            masterKeyUri = MASTER_KEY_URI,
            keyStoreSemaphore = keyStoreSemaphore,
            keysetConfig = TinkPrimitiveProvider.KeysetConfig(
                keyTemplate = KeyTemplates.get(AEAD_KEY_TEMPLATE),
                prefsName = PREFS_NAME,
                alias = KEYSET_NAME,
                cacheKeyset = false,
            ),
        )
    }

    private fun generateMasterKey() {
        val spec = KeyGenParameterSpec.Builder(
            MASTER_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }
            .generateKey()
    }

    @Test
    fun `never run Tink's master key check or generation when creating keyset`() = runTest {
        generateMasterKey()
        fakeKeyStoreRule.forceContainsAlias(Result.success(false))

        TinkPrimitiveProvider.getAead(createParams())

        fakeKeyStoreRule.getCallCount(FakeKeyStoreMethod.CONTAINS_ALIAS) shouldBe 0
        fakeKeyStoreRule.getKeyHistory(MASTER_KEY_ALIAS) shouldHaveSize 1
    }

    @Test
    fun `write keyset encrypted with master key`() = runTest {
        generateMasterKey()
        val ciphertext = TinkPrimitiveProvider.getAead(createParams()).encrypt(PLAINTEXT, ASSOCIATED_DATA)

        getKeysetHandle(
            context = context,
            masterKeyUri = MASTER_KEY_URI,
            keysetPrefsName = PREFS_NAME,
            keysetAlias = KEYSET_NAME,
        ).getAead().decrypt(ciphertext, ASSOCIATED_DATA) shouldBe PLAINTEXT
    }

    private fun KeysetHandle.getAead(): Aead = getPrimitive(RegistryConfiguration.get(), Aead::class.java)

    /**
     * Runs on the project's Tink version. It covers the minimum version that the BOM enforces only while
     * the version catalog stays on that version.
     */
    @Test
    fun `Tink's AndroidKeysetManager reads keyset written by Guardian`() = runTest {
        generateMasterKey()
        val ciphertext = TinkPrimitiveProvider.getAead(createParams()).encrypt(PLAINTEXT, ASSOCIATED_DATA)

        AndroidKeysetManager.Builder()
            .withSharedPref(context, KEYSET_NAME, PREFS_NAME)
            .withMasterKeyUri(MASTER_KEY_URI)
            .build()
            .keysetHandle
            .getAead()
            .decrypt(ciphertext, ASSOCIATED_DATA) shouldBe PLAINTEXT
    }

    @Test
    fun `throw KeyStoreException and write no keyset when master key is missing`() = runTest {
        val exception = shouldThrow<KeyStoreException> { TinkPrimitiveProvider.getAead(createParams()) }

        exception.message shouldBe "the master key $MASTER_KEY_URI exists but is unusable"
        exception.cause.shouldBeInstanceOf<InvalidKeyException>()
        prefs.contains(KEYSET_NAME).shouldBeFalse()
        fakeKeyStoreRule.getKeyHistory(MASTER_KEY_ALIAS) shouldHaveSize 0
    }

    @Test
    fun `throw KeyStoreException and write no keyset when loading master key throws`() = runTest {
        testUnusableMasterKey(cause = UnrecoverableKeyException("injected"))
    }

    private suspend fun testUnusableMasterKey(cause: Exception) {
        generateMasterKey()
        fakeKeyStoreRule.forceGetKey(Result.failure(cause))

        val exception = shouldThrow<KeyStoreException> { TinkPrimitiveProvider.getAead(createParams()) }

        exception.message shouldBe "the master key $MASTER_KEY_URI exists but is unusable"
        exception.cause shouldBeSameInstanceAs cause
        prefs.contains(KEYSET_NAME).shouldBeFalse()
    }

    @Test
    fun `throw KeyStoreException and write no keyset when loading master key throws ProviderException`() = runTest {
        testUnusableMasterKey(cause = ProviderException("injected"))
    }

    @Test
    fun `write exactly one keyset on concurrent first use`() = runTest {
        generateMasterKey()

        val aeads = (0 until 8).map {
            async(Dispatchers.Default) { TinkPrimitiveProvider.getAead(createParams()) }
        }.awaitAll()

        ShadowSharedPreferencesEditor.commitCount shouldBe 1
        aeads.forAll { encryptingAead ->
            val ciphertext = encryptingAead.encrypt(PLAINTEXT, ASSOCIATED_DATA)
            aeads.forAll { it.decrypt(ciphertext, ASSOCIATED_DATA) shouldBe PLAINTEXT }
        }
    }

    @Test
    fun `read keyset stored in cleartext`() = runTest {
        generateMasterKey()
        val cleartextKeyset = KeysetHandle.generateNew(KeyTemplates.get(AEAD_KEY_TEMPLATE))
        val storedKeyset = Hex.encode(TinkProtoKeysetFormat.serializeKeyset(cleartextKeyset, InsecureSecretKeyAccess.get()))
        prefs.edit().putString(KEYSET_NAME, storedKeyset).commit()
        val ciphertext = cleartextKeyset.getAead().encrypt(PLAINTEXT, ASSOCIATED_DATA)

        val aead = TinkPrimitiveProvider.getAead(createParams())

        aead.decrypt(ciphertext, ASSOCIATED_DATA) shouldBe PLAINTEXT
        prefs.getString(KEYSET_NAME, null) shouldBe storedKeyset
    }

    @Test
    fun `throw IOException when keyset write fails`() = runTest {
        generateMasterKey()
        ShadowSharedPreferencesEditor.failCommits = true

        shouldThrow<IOException> { TinkPrimitiveProvider.getAead(createParams()) }

        prefs.contains(KEYSET_NAME).shouldBeFalse()
    }
}
