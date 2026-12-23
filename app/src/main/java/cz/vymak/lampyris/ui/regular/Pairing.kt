package cz.vymak.lampyris.ui.regular

/** [payment] could be what was expected as [place]; the smaller [distance], the better it fits. */
internal class Fit<P, E>(val place: P, val payment: E, val distance: Double)

/**
 * Gives each payment to at most one place and each place at most one payment. The best fitting pairs go first; then two
 * pairs swap their payments while that brings all of them closer together. When a company raises two contracts by a tenth,
 * the new price of the cheaper one may be nearer to the old price of the other.
 */
internal fun <P, E> pair(fits: List<Fit<P, E>>): Map<P, E> {
    val paymentOf = LinkedHashMap<P, Fit<P, E>>()
    val placeOf = HashMap<E, P>()
    for (fit in fits.sortedBy { it.distance }) {
        if (fit.place in paymentOf || fit.payment in placeOf) continue
        paymentOf[fit.place] = fit
        placeOf[fit.payment] = fit.place
    }
    val distances = fits.associateBy { it.place to it.payment }
    repeat(MAX_ROUNDS) {
        var swapped = false
        for (fit in fits) {
            // [fit] would take the payment of another place, which would get the one this place has now.
            val mine = paymentOf[fit.place] ?: continue
            val other = placeOf[fit.payment]?.let(paymentOf::get) ?: continue
            if (other.place == fit.place) continue
            val back = distances[other.place to mine.payment] ?: continue
            if (fit.distance + back.distance >= mine.distance + other.distance - EPSILON) continue
            paymentOf[fit.place] = fit
            paymentOf[back.place] = back
            placeOf[fit.payment] = fit.place
            placeOf[back.payment] = back.place
            swapped = true
        }
        if (!swapped) return paymentOf.mapValues { it.value.payment }
    }
    return paymentOf.mapValues { it.value.payment }
}

/** Every swap lowers the sum, so it ends by itself; this only guards against a mistake. */
private const val MAX_ROUNDS = 50
private const val EPSILON = 1e-9
