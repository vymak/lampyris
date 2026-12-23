package cz.vymak.lampyris.domain.matching

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Amount window of a subscription's matching rule (its editor makes the rule, the ledger of the offline mode keeps it up to
 * date): the minimum minus 1 % rounded down and the maximum plus 1 % rounded up, both to 2 decimals (the rule engine
 * compares absolute amounts).
 */
internal fun ruleAmountBounds(min: BigDecimal, max: BigDecimal): Pair<BigDecimal, BigDecimal> {
    val lower = min.multiply(BigDecimal("0.99")).setScale(2, RoundingMode.FLOOR).max(BigDecimal.ZERO.setScale(2))
    val upper = max.multiply(BigDecimal("1.01")).setScale(2, RoundingMode.CEILING)
    return lower to upper
}
