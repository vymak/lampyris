package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.demo.DemoManagementRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.i18n.AppTexts

/** [ManagementRepository] of the offline mode, by the rules of [ledger] (the same as in the demo). */
internal class LocalManagementRepository(
    private val local: LocalFireflyRepository,
    private val ledger: DemoManagementRepository = DemoManagementRepository(local),
) : ManagementRepository by ledger {

    override suspend fun updateAccount(id: String, draft: AccountDraft): Account {
        // Amounts of its transactions are in the old currency and there are no rates to convert them.
        val fixed = local.readLedger {
            val account = findAccount(id)
            val code = draft.currencyCode?.trim()?.takeIf { it.isNotEmpty() }
            account != null && code != null && !code.equals(account.currency.code, ignoreCase = true) &&
                index.groupsByAccount[id].orEmpty().isNotEmpty()
        }
        if (fixed) {
            val message = AppTexts.string(R.string.local_currency_fixed)
            throw FireflyException.Validation(message, mapOf("currency_code" to listOf(message)))
        }
        return ledger.updateAccount(id, draft)
    }
}
