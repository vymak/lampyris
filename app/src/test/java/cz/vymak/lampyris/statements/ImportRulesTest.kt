package cz.vymak.lampyris.statements

import cz.vymak.lampyris.data.local.TestPhone
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.RuleTrigger
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.lang.reflect.Proxy
import java.math.BigDecimal

/** The suggestions of an import and the rules that then run on the stored transaction. */
class ImportRulesTest {

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory) }

    @Test
    fun `a rule of a switched-off group suggests nothing for an import`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", opening = "10000")
        suspend fun rule(group: String, active: Boolean, text: String, category: String) {
            val id = phone.management.createRuleGroup(RuleGroupDraft(title = group, active = active)).id
            phone.management.createRule(
                RuleDraft(
                    groupId = id, title = group,
                    triggers = listOf(RuleTrigger("description_contains", text)), actions = listOf(RuleAction("set_category", category)),
                ),
            )
        }
        rule("Stará pravidla", active = false, text = "Albert", category = "Jídlo")
        rule("Pravidla", active = true, text = "Lékárna", category = "Zdraví")

        val noAi = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(AiRepository::class.java)) { _, method, _ -> error(method.name) }
        val importer = ImportData(phone.repository, phone.management, noAi as AiRepository)
        val rows = listOf("Albert", "Lékárna").mapIndexed { index, text ->
            StatementRow(index, phone.today, null, BigDecimal("-100"), "CZK", description = text, externalId = "banka-$index")
        }
        val statement = ParsedStatement(
            StatementFormat.entries.first(), null, null, "CZK", phone.today.minusDays(5), phone.today, null, rows,
        )
        val planned = ImportPlan.plan(rows, importer.context(bank, phone.repository.accounts(AccountListType.ASSET), statement))
        assertEquals(listOf("", "Zdraví"), planned.map { it.categoryName })
        assertEquals(listOf(null, "Zdraví"), planned.map { importer.write(it, bank).group?.first?.categoryName })
    }
}
