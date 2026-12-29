package splittheline.scanner

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import splittheline.core.ParityScript

/** Room and Android Keystore keys come to the same account as SQLite and Java keys on the JVM. */
class ParityTest {
    @get:Rule val phones = TestPhones()

    @Test
    fun androidComesToTheExpectedAccount() {
        assertEquals(
            ParityScript.expected().joinToString("\n"),
            ParityScript.play(phones).joinToString("\n"),
        )
    }
}
