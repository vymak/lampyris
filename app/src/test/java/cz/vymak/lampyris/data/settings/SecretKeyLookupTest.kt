package cz.vymak.lampyris.data.settings

import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStore
import java.security.KeyStoreSpi
import java.security.UnrecoverableKeyException
import java.security.cert.Certificate
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** A key that is not found is made anew, and everything sealed with the former one is lost with that. */
class SecretKeyLookupTest {

    /** The lookups of the Android Keystore since Android 12 (AndroidKeyStoreSpi): only [engineGetKey] tells a failure. */
    private class AndroidKeystore : KeyStoreSpi() {
        var key: SecretKey? = SecretKeySpec(ByteArray(32), "AES")
        var fails = false

        override fun engineContainsAlias(alias: String?): Boolean = !fails && key != null
        override fun engineGetKey(alias: String?, password: CharArray?): Key? =
            if (fails) throw UnrecoverableKeyException("SYSTEM_ERROR") else key
        override fun engineGetEntry(alias: String?, protParam: KeyStore.ProtectionParameter?): KeyStore.Entry? =
            if (engineContainsAlias(alias)) KeyStore.SecretKeyEntry(key) else null

        override fun engineIsKeyEntry(alias: String?): Boolean = engineContainsAlias(alias)
        override fun engineIsCertificateEntry(alias: String?): Boolean = false
        override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
        override fun engineGetCertificate(alias: String?): Certificate? = null
        override fun engineGetCertificateAlias(cert: Certificate?): String? = null
        override fun engineGetCreationDate(alias: String?): Date? = null
        override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = Unit
        override fun engineDeleteEntry(alias: String?) = Unit
        override fun engineAliases(): Enumeration<String> = Collections.emptyEnumeration()
        override fun engineSize(): Int = 0
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
    }

    private val keystore = AndroidKeystore()
    private val store = object : KeyStore(keystore, null, "test") {}.apply { load(null) }

    @Test
    fun `the strict lookup does not take a failure for a missing key`() {
        assertSame(keystore.key, store.secretKey("texts", strict = true))
        assertSame(keystore.key, store.secretKey("texts", strict = false))
        keystore.fails = true
        assertThrows(UnrecoverableKeyException::class.java) { store.secretKey("texts", strict = true) }
        assertNull(store.secretKey("texts", strict = false), "why the strict one is needed")
        keystore.fails = false
        keystore.key = null
        assertNull(store.secretKey("texts", strict = true), "a key that was never made")
        assertNull(store.secretKey("texts", strict = false))
    }
}
