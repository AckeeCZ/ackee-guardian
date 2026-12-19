package io.github.ackeecz.guardian.core.keystore.android

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.github.ackeecz.guardian.core.internal.AndroidTestWithKeyStore
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

private const val MISSING_ALIAS = "missing alias"
private const val SECRET_KEY_ALIAS = "secret key alias"
private const val KEY_PAIR_ALIAS = "key pair alias"

internal class SynchronizedAndroidKeyStoreTest : AndroidTestWithKeyStore() {

    private lateinit var underTest: SynchronizedAndroidKeyStore

    @Before
    fun setUp() {
        underTest = SynchronizedAndroidKeyStore()
    }

    @Test
    fun `getKey returns null for missing alias`() = runTest {
        underTest.getKey(MISSING_ALIAS, null).shouldBeNull()
    }

    @Test
    fun `getKey returns existing key`() = runTest {
        val expected = generateSecretKey()

        underTest.getKey(SECRET_KEY_ALIAS, null) shouldBe expected
    }

    private fun generateSecretKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            SECRET_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        ).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE_ID)
            .apply { init(spec) }
            .generateKey()
    }

    @Test
    fun `getCertificateChain returns null for missing alias`() = runTest {
        underTest.getCertificateChain(MISSING_ALIAS).shouldBeNull()
    }

    @Test
    fun `getCertificateChain returns chain of key pair`() = runTest {
        generateKeyPair()
        val expected = underTest.getEntry(KEY_PAIR_ALIAS, null)
            .shouldBeInstanceOf<KeyStore.PrivateKeyEntry>()
            .certificateChain

        underTest.getCertificateChain(KEY_PAIR_ALIAS) shouldBe expected
    }

    @Test
    fun `getCertificate returns null for missing alias`() = runTest {
        underTest.getCertificate(MISSING_ALIAS).shouldBeNull()
    }

    @Test
    fun `getCertificate returns null for secret key`() = runTest {
        generateSecretKey()

        underTest.getCertificate(SECRET_KEY_ALIAS).shouldBeNull()
    }

    @Test
    fun `getCertificate returns certificate of key pair`() = runTest {
        generateKeyPair()
        val expected = underTest.getEntry(KEY_PAIR_ALIAS, null)
            .shouldBeInstanceOf<KeyStore.PrivateKeyEntry>()
            .certificate

        underTest.getCertificate(KEY_PAIR_ALIAS) shouldBe expected
    }

    private fun generateKeyPair() {
        val spec = KeyGenParameterSpec.Builder(KEY_PAIR_ALIAS, KeyProperties.PURPOSE_SIGN).build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEY_STORE_ID)
            .apply { initialize(spec) }
            .generateKeyPair()
    }

    @Test
    fun `getCreationDate returns null for missing alias`() = runTest {
        underTest.getCreationDate(MISSING_ALIAS).shouldBeNull()
    }

    @Test
    fun `getCreationDate returns date of existing key`() = runTest {
        generateSecretKey()

        underTest.getCreationDate(SECRET_KEY_ALIAS).shouldNotBeNull()
    }

    @Test
    fun `getEntry returns null for missing alias`() = runTest {
        underTest.getEntry(MISSING_ALIAS, null).shouldBeNull()
    }

    @Test
    fun `getEntry returns existing entry`() = runTest {
        val expected = generateSecretKey()

        underTest.getEntry(SECRET_KEY_ALIAS, null)
            .shouldBeInstanceOf<KeyStore.SecretKeyEntry>()
            .secretKey shouldBe expected
    }

    @Test
    fun `getCertificateAlias returns alias of known certificate`() = runTest {
        generateKeyPair()
        val certificate = underTest.getEntry(KEY_PAIR_ALIAS, null)
            .shouldBeInstanceOf<KeyStore.PrivateKeyEntry>()
            .certificate

        underTest.getCertificateAlias(certificate) shouldBe KEY_PAIR_ALIAS
    }

    @Test
    fun `getCertificateAlias returns null for unknown certificate`() = runTest {
        generateKeyPair()
        val certificate = underTest.getEntry(KEY_PAIR_ALIAS, null)
            .shouldBeInstanceOf<KeyStore.PrivateKeyEntry>()
            .certificate
        underTest.deleteEntry(KEY_PAIR_ALIAS)

        underTest.getCertificateAlias(certificate).shouldBeNull()
    }
}
