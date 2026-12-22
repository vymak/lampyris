package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.data.demo.DemoManagementRepository
import cz.vymak.lampyris.domain.ManagementRepository

/**
 * [ManagementRepository] of the offline mode: the ledger's own rules, the same as in the demo. What differs without
 * exchange rates (the currency of an account in use is fixed) the ledger decides by [LocalCurrencies.converts], in one
 * step with the write.
 */
internal class LocalManagementRepository(local: LocalFireflyRepository) :
    ManagementRepository by DemoManagementRepository(local)
