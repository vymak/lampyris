package cz.vymak.lampyris.ui.recurrences

import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.unsupported
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** "Enter income" of the balance outlook opens an income, not the expense a new recurring transaction usually is. */
@OptIn(ExperimentalCoroutinesApi::class)
class RecurrenceEditorTypeTest {

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun typeOf(newType: TransactionType) =
        RecurrenceEditorViewModel(unsupported<FireflyRepository>(), unsupported<ManagementRepository>(), null, newType = newType).state.value

    @Test
    fun `a new recurring transaction starts as what was asked for`() {
        assertEquals(TransactionType.DEPOSIT, typeOf(TransactionType.DEPOSIT).form.type)
        assertEquals(TransactionType.WITHDRAWAL, typeOf(TransactionType.WITHDRAWAL).form.type)
        // Only what the app can create.
        assertEquals(TransactionType.WITHDRAWAL, typeOf(TransactionType.RECONCILIATION).form.type)
    }
}
