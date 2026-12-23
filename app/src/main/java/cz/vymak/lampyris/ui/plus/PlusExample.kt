package cz.vymak.lampyris.ui.plus

import androidx.compose.runtime.Composable
import cz.vymak.lampyris.ui.months.MonthlyScreen
import cz.vymak.lampyris.ui.outlook.OutlookScreen
import cz.vymak.lampyris.ui.regular.PaymentMonitorScreen
import cz.vymak.lampyris.ui.reserve.ReserveScreen
import cz.vymak.lampyris.ui.spending.SpendingCalendarScreen
import cz.vymak.lampyris.ui.year.YearScreen

/** One function of Lampyris Plus with the sample data of [LocalPlusExample]. Its rows lead nowhere else. */
@Composable
internal fun PlusExample(function: PlusFunction, onBack: () -> Unit) = when (function) {
    PlusFunction.OUTLOOK -> OutlookScreen(onBack = onBack, onAddIncome = {}, offers = PlusOffers.None)
    PlusFunction.PAYMENT_MONITOR -> PaymentMonitorScreen(onBack = onBack, onAddSubscription = null, offers = PlusOffers.None)
    PlusFunction.RESERVE -> ReserveScreen(onBack = onBack, offers = PlusOffers.None)
    PlusFunction.YEAR ->
        YearScreen(onBack = onBack, onOpenCategory = { _, _ -> }, onOpenMerchant = { _, _ -> }, onOpenTransaction = {}, offers = PlusOffers.None)
    PlusFunction.MONTHLY -> MonthlyScreen(onBack = onBack, onOpenTransactions = { _, _, _ -> }, offers = PlusOffers.None)
    PlusFunction.CALENDAR ->
        SpendingCalendarScreen(initialMonth = null, onBack = onBack, onOpenTransaction = {}, offers = PlusOffers.None)
}
