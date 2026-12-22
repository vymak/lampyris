package cz.vymak.lampyris.ui.rules

import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleTrigger

/**
 * The stored rule that [sent] created although its request failed, or null. A title that was free was chosen for
 * [sent], so a rule with the same title, triggers and actions is that rule: only the answer was lost. Look here before
 * creating a rule again; a new unique title ("... (2)") would add a second identical one.
 */
internal fun List<Rule>.findSent(sent: RuleDraft): Rule? = firstOrNull { rule ->
    plain(rule.title) == plain(sent.title) &&
        rule.triggers.map { it.key() } == sent.triggers.map { it.key() } &&
        rule.actions.map { it.key() } == sent.actions.map { it.key() }
}

/** The server trims texts and may store special spaces as plain ones. */
private fun plain(text: String): String = text.replace(ANY_SPACES, " ").trim()

private fun RuleTrigger.key() = Triple(type, plain(RuleValues.normalizeTrigger(type, value)), prohibited)

private fun RuleAction.key() = type to plain(RuleValues.normalizeAction(type, value))

private val ANY_SPACES = Regex("[\\s\\u00A0\\u202F]+")
