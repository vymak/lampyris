package cz.vymak.lampyris.data.settings

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** The real Android Keystore, which JVM tests do not have. The key is one of the test only. */
@RunWith(AndroidJUnit4::class)
class TokenCipherTest {

    private val strict = TokenCipher(ALIAS, strictLookup = true)

    @After
    fun tearDown() = strict.deleteKey()

    /** The strict lookup refuses to make a key after a failure; that there is none yet is no failure. */
    @Test
    fun theStrictLookupMakesTheFirstKeyAndFindsItAgain() {
        strict.deleteKey()
        val sealed = strict.encrypt("tajné")
        assertEquals("tajné", strict.decrypt(sealed))
        assertEquals("tajné", TokenCipher(ALIAS, strictLookup = true).decrypt(strict.encrypt("tajné")))
        // The key an older version has made is the same one.
        assertEquals("tajné", TokenCipher(ALIAS).decrypt(sealed))
        assertFalse(strict.isKeyBroken())
        assertEquals("tajné", strict.decrypt(sealed))
        strict.deleteKey()
        assertNull(strict.decrypt(sealed))
        assertEquals("nové", strict.decrypt(strict.encrypt("nové")))
    }

    private companion object {
        const val ALIAS = "lampyris_test_strict_lookup"
    }
}
