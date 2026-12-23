package cz.vymak.lampyris.ui.history

import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.TransactionListType
import kotlinx.coroutines.CancellationException
import java.time.LocalDate

/**
 * Whether there is any transaction in the year before [day]: only then a free screen may speak of the earlier months that
 * belong to Lampyris Plus. False also when the question fails, so nothing is promised that is not there.
 */
internal suspend fun hasEarlierTransactions(repository: FireflyRepository, day: LocalDate): Boolean = try {
    repository.transactions(page = 1, type = TransactionListType.WITHDRAWAL, start = day.minusYears(1), end = day.minusDays(1)).items.isNotEmpty()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    false
}
