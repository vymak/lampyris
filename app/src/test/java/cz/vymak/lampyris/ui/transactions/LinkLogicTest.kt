package cz.vymak.lampyris.ui.transactions

import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.LinkType
import cz.vymak.lampyris.domain.TransactionLink
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.dataOrNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class LinkLogicTest {

    // ---- Direction, endpoints, types ----

    @Test
    fun `endpoints put this split on the inward side for OUTWARD and on the outward side for INWARD`() {
        assertEquals("own" to "other", linkEndpoints(LinkDirection.OUTWARD, "own", "other"))
        assertEquals("other" to "own", linkEndpoints(LinkDirection.INWARD, "own", "other"))
        assertEquals(LinkDirection.INWARD, LinkDirection.OUTWARD.reversed())
        assertEquals(LinkDirection.OUTWARD, LinkDirection.INWARD.reversed())
    }

    @Test
    fun `a withdrawal starts as the refunded side unless the other one is a withdrawal too`() {
        assertEquals(LinkDirection.INWARD, defaultLinkDirection(TransactionType.WITHDRAWAL, TransactionType.DEPOSIT))
        assertEquals(LinkDirection.INWARD, defaultLinkDirection(TransactionType.WITHDRAWAL, TransactionType.TRANSFER))
        assertEquals(LinkDirection.INWARD, defaultLinkDirection(TransactionType.WITHDRAWAL, null))
        assertEquals(LinkDirection.OUTWARD, defaultLinkDirection(TransactionType.WITHDRAWAL, TransactionType.WITHDRAWAL))
        assertEquals(LinkDirection.OUTWARD, defaultLinkDirection(TransactionType.DEPOSIT, TransactionType.WITHDRAWAL))
        assertEquals(LinkDirection.OUTWARD, defaultLinkDirection(TransactionType.TRANSFER, TransactionType.WITHDRAWAL))
        assertEquals(LinkDirection.OUTWARD, defaultLinkDirection(TransactionType.DEPOSIT, null))
    }

    @Test
    fun `only the non-editable seeded types get Czech texts`() {
        assertEquals(DefaultLinkType.RELATED, Related.defaultType)
        assertEquals(DefaultLinkType.REFUND, Refund.defaultType)
        assertEquals(DefaultLinkType.PAID, Paid.defaultType)
        assertEquals(DefaultLinkType.REIMBURSEMENT, Reimbursement.defaultType)
        assertNull(Refund.copy(editable = true).defaultType)
        assertNull(Custom.defaultType)
    }

    @Test
    fun `Related and custom types with equal phrases are symmetric`() {
        assertTrue(Related.isSymmetric)
        assertFalse(Refund.isSymmetric)
        assertFalse(Custom.isSymmetric)
        assertTrue(Custom.copy(inward = "souvisí", outward = " Souvisí ").isSymmetric)
    }

    @Test
    fun `seeded types come first in a fixed order and Related is preselected`() {
        val other = LinkType("8", "Bonus", inward = "a", outward = "b", editable = true)
        val sorted = sortLinkTypes(listOf(Custom, Reimbursement, other, Paid, Related, Refund))
        // Related, Refund, Paid, Reimbursement, then the others by name.
        assertEquals(listOf(Related, Refund, Paid, Reimbursement, other, Custom), sorted)
        assertEquals("4", defaultLinkTypeId(sorted))
        assertEquals("9", defaultLinkTypeId(listOf(Custom)))
        assertNull(defaultLinkTypeId(emptyList()))
    }

    @Test
    fun `a pair is linked in either direction whatever the type`() {
        val links = listOf(link("1", inward = "a", outward = "b", type = "1"))
        assertTrue(links.connects("a", "b"))
        assertTrue(links.connects("b", "a"))
        assertFalse(links.connects("a", "c"))
    }

    @Test
    fun `a 422 on both journal fields means already linked`() {
        val both = FireflyException.Validation(
            "Already have a link between inward and outward. (and 1 more error)",
            mapOf("inward_id" to listOf("Already have a link between inward and outward."), "outward_id" to listOf("x")),
        )
        val one = FireflyException.Validation("Invalid inward ID.", mapOf("inward_id" to listOf("Invalid inward ID.")))
        assertTrue(isAlreadyLinkedError(both))
        assertFalse(isAlreadyLinkedError(one))
        assertFalse(isAlreadyLinkedError(FireflyException.NotFound()))
    }

    // ---- Loading the links of a transaction ----

    @Test
    fun `links are deduplicated, oriented from this transaction and sorted by split and id`() = runBlocking {
        val own = group("10", split("101", TransactionType.WITHDRAWAL), split("102", TransactionType.WITHDRAWAL))
        val refund = group("20", split("201", TransactionType.DEPOSIT))
        val other = group("30", split("301", TransactionType.WITHDRAWAL), split("302", TransactionType.WITHDRAWAL))
        val intra = link("7", inward = "101", outward = "102", type = "4")
        val extras = FakeExtras(
            linksByJournal = mapOf(
                // The refund deposit 201 refunds split 101; split 102 relates to 302; 101 and 102 are linked too.
                "101" to listOf(link("12", inward = "201", outward = "101", type = "1"), intra),
                "102" to listOf(intra, link("5", inward = "102", outward = "302", type = "99"), link("8", "102", "999", "4")),
            ),
            groupsByJournal = mapOf("201" to refund, "302" to other),
        )

        val links = fetchLinksOfGroup(extras, own)
        assertEquals(listOf("12", "7", "5", "8"), links.map { it.id })

        val rows = resolveLinkRows(extras, own, links, listOf(Related, Refund))
        // 999 is gone (404) -> hidden; 101's links first (7 before 12), then 102's.
        assertEquals(listOf("7", "12", "5"), rows.map { it.id })

        val intraRow = rows[0]
        assertEquals(LinkDirection.OUTWARD, intraRow.direction)
        assertEquals("101", intraRow.ownJournalId)
        assertSame(own, intraRow.otherGroup)
        assertEquals("102", intraRow.otherSplit.journalId)
        assertEquals(Related, intraRow.type)

        val refundRow = rows[1]
        assertEquals(LinkDirection.INWARD, refundRow.direction)
        assertEquals("101", refundRow.ownJournalId)
        assertEquals("20", refundRow.otherGroup.id)
        assertEquals(Refund, refundRow.type)

        val unknownTypeRow = rows[2]
        assertNull(unknownTypeRow.type)
        assertEquals("30", unknownTypeRow.otherGroup.id)
        assertEquals("302", unknownTypeRow.otherSplit.journalId)
        assertEquals(LinkDirection.OUTWARD, unknownTypeRow.direction)

        // Own journals need no request; every other journal is asked once.
        assertEquals(setOf("201", "302", "999"), extras.groupRequests.toSet())
        assertEquals(3, extras.groupRequests.size)
    }

    @Test
    fun `a journal that is gone has no links`() = runBlocking {
        val own = group("10", split("101", TransactionType.WITHDRAWAL))
        assertTrue(fetchLinksOfGroup(FakeExtras(linksByJournal = emptyMap()), own).isEmpty())
    }

    // ---- Editor ----

    @Test
    fun `editor loads types, preselects Related and shows the recent transactions without this one`() = runTest {
        val fixture = EditorFixture(this)
        runCurrent()

        val state = fixture.editor.state.value
        assertEquals(listOf(Related, Refund, Custom), state.types.dataOrNull)
        assertEquals("4", state.typeId)
        assertEquals(listOf(""), fixture.queries)
        assertEquals(listOf("20", "30"), state.results.dataOrNull?.map { it.id })
        assertTrue(state.moreResults)
        assertFalse(state.searching)
        fixture.editor.close()
    }

    @Test
    fun `typed text is searched after the pause, the search key searches at once`() = runTest {
        val fixture = EditorFixture(this)
        runCurrent()
        fixture.editor.onQueryChange("alz")
        fixture.editor.onQueryChange("alza")
        advanceTimeBy(399)
        runCurrent()
        assertEquals(listOf(""), fixture.queries)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf("", "alza"), fixture.queries)

        fixture.editor.onQueryChange("  vratka ")
        fixture.editor.onSearch()
        runCurrent()
        assertEquals(listOf("", "alza", "vratka"), fixture.queries)
        advanceUntilIdle()
        // The debounced value is the same text: no second request.
        assertEquals(listOf("", "alza", "vratka"), fixture.queries)
        fixture.editor.close()
    }

    @Test
    fun `refund of a purchase is sent with the refund as inward and swapping reverses it`() = runTest {
        val fixture = EditorFixture(this)
        runCurrent()
        val editor = fixture.editor
        editor.selectType("1")
        editor.pick(fixture.results.first { it.id == "20" })
        assertTrue(editor.state.value.target?.loading == true)
        runCurrent()

        var state = editor.state.value
        assertEquals("201", state.target?.journalId)
        // This is a withdrawal, the picked one a deposit: "Tato transakce je (částečně) vrácena transakcí …".
        assertEquals(LinkDirection.INWARD, state.direction)
        assertTrue(state.canSwap)
        assertTrue(state.canCreate)

        editor.onNotesChange("  Reklamace  ")
        editor.create()
        assertTrue(editor.state.value.creating)
        runCurrent()
        assertEquals(listOf(CreateCall("1", inward = "201", outward = "101", notes = "Reklamace")), fixture.created)
        val row = fixture.createdRows.single()
        assertEquals(LinkDirection.INWARD, row.direction)
        assertEquals("101", row.ownJournalId)
        assertEquals("201", row.otherSplit.journalId)

        editor.swapDirection()
        state = editor.state.value
        assertEquals(LinkDirection.OUTWARD, state.direction)
        editor.create()
        runCurrent()
        assertEquals(CreateCall("1", inward = "101", outward = "201", notes = "Reklamace"), fixture.created.last())
        editor.close()
    }

    @Test
    fun `Related cannot be swapped and is sent as outward`() = runTest {
        val fixture = EditorFixture(this)
        runCurrent()
        val editor = fixture.editor
        editor.pick(fixture.results.first { it.id == "20" })
        runCurrent()
        editor.swapDirection()
        val state = editor.state.value
        assertFalse(state.canSwap)
        assertNull(state.manualDirection)
        assertEquals(LinkDirection.OUTWARD, state.direction)
        editor.create()
        runCurrent()
        assertEquals(CreateCall("4", inward = "101", outward = "201", notes = null), fixture.created.single())
        editor.close()
    }

    @Test
    fun `a split transaction waits for the user's split choice`() = runTest {
        val fixture = EditorFixture(this)
        runCurrent()
        val editor = fixture.editor
        // The search copy holds only the matching split 302, so it is preselected.
        editor.pick(group("30", split("302", TransactionType.WITHDRAWAL)))
        runCurrent()
        assertEquals("302", editor.state.value.target?.journalId)
        assertEquals(2, editor.state.value.target?.group?.splits?.size)

        editor.clearTarget()
        editor.pick(fixture.results.first { it.id == "30" })
        runCurrent()
        assertNull(editor.state.value.target?.journalId)
        assertFalse(editor.state.value.canCreate)
        editor.chooseTargetSplit("301")
        assertTrue(editor.state.value.canCreate)
        editor.close()
    }

    @Test
    fun `an existing link between the two splits blocks creating`() = runTest {
        val fixture = EditorFixture(this, existing = listOf(link("3", inward = "201", outward = "101", type = "1")))
        runCurrent()
        val editor = fixture.editor
        editor.pick(fixture.results.first { it.id == "20" })
        runCurrent()
        assertTrue(editor.state.value.alreadyLinked)
        assertFalse(editor.state.value.canCreate)
        editor.create()
        runCurrent()
        assertTrue(fixture.created.isEmpty())
        editor.close()
    }

    @Test
    fun `a failed create keeps the editor open and a network failure asks for a reload`() = runTest {
        val fixture = EditorFixture(this)
        runCurrent()
        val editor = fixture.editor
        editor.pick(fixture.results.first { it.id == "20" })
        runCurrent()

        fixture.createFailure = FireflyException.Validation(
            "Already have a link",
            mapOf("inward_id" to listOf("Already"), "outward_id" to listOf("Already")),
        )
        editor.create()
        runCurrent()
        assertTrue(isAlreadyLinkedError(editor.state.value.error!!))
        assertFalse(editor.state.value.creating)
        assertEquals(0, fixture.unknownOutcomes)

        fixture.createFailure = FireflyException.Network(IOException("timeout"))
        editor.create()
        runCurrent()
        assertTrue(editor.state.value.error is FireflyException.Network)
        assertEquals(1, fixture.unknownOutcomes)
        assertTrue(fixture.createdRows.isEmpty())
        editor.close()
    }

    // ---- Fixtures ----

    private data class CreateCall(val typeId: String, val inward: String, val outward: String, val notes: String?)

    private class EditorFixture(scope: TestScope, existing: List<TransactionLink> = emptyList()) {
        val own = group("10", split("101", TransactionType.WITHDRAWAL))
        val results = listOf(
            own,
            group("20", split("201", TransactionType.DEPOSIT)),
            group("30", split("301", TransactionType.WITHDRAWAL), split("302", TransactionType.WITHDRAWAL)),
        )
        val queries = mutableListOf<String>()
        val created = mutableListOf<CreateCall>()
        val createdRows = mutableListOf<LinkRow>()
        var createFailure: Exception? = null
        var unknownOutcomes = 0

        val editor = LinkEditor(
            parentScope = scope.backgroundScope,
            ownGroup = own,
            existingLinks = existing,
            fetchLinkTypes = { listOf(Custom, Refund, Related) },
            findTransactions = { query ->
                queries += query
                Page(items = results, currentPage = 1, totalPages = 2, total = 60)
            },
            loadTransaction = { id -> results.first { it.id == id } },
            createLink = { typeId, inward, outward, notes ->
                createFailure?.let { throw it }
                created += CreateCall(typeId, inward, outward, notes)
                TransactionLink(id = "${created.size + 40}", linkTypeId = typeId, inwardJournalId = inward,
                    outwardJournalId = outward, notes = notes)
            },
            onCreated = { createdRows += it },
            onWriteOutcomeUnknown = { unknownOutcomes++ },
        )
    }

    private class FakeExtras(
        private val linksByJournal: Map<String, List<TransactionLink>>,
        private val groupsByJournal: Map<String, TransactionGroup> = emptyMap(),
    ) : ExtrasRepository {
        val groupRequests = mutableListOf<String>()
        override val changes: SharedFlow<Unit> = MutableSharedFlow()
        override suspend fun linkTypes(): List<LinkType> = listOf(Related, Refund)
        override suspend fun linksOfJournal(journalId: String): List<TransactionLink> =
            linksByJournal[journalId] ?: throw FireflyException.NotFound()

        override suspend fun groupOfJournal(journalId: String): TransactionGroup {
            groupRequests += journalId
            return groupsByJournal[journalId] ?: throw FireflyException.NotFound()
        }

        override suspend fun createLink(
            linkTypeId: String,
            inwardJournalId: String,
            outwardJournalId: String,
            notes: String?,
        ): TransactionLink = error("unused")

        override suspend fun deleteLink(linkId: String) = error("unused")
        override suspend fun expensesByCounterparty(start: LocalDate, end: LocalDate): List<NamedAmount> = error("unused")
        override suspend fun expensesByTag(start: LocalDate, end: LocalDate): List<NamedAmount> = error("unused")
        override suspend fun incomeByRevenue(start: LocalDate, end: LocalDate): List<NamedAmount> = error("unused")
        override suspend fun exportTransactionsCsv(start: LocalDate, end: LocalDate, target: File) = error("unused")
    }

    private companion object {
        val Refund = LinkType("1", "Refund", inward = "is (partially) refunded by", outward = "(partially) refunds", editable = false)
        val Paid = LinkType("2", "Paid", inward = "is (partially) paid for by", outward = "(partially) pays for", editable = false)
        val Reimbursement = LinkType(
            "3",
            "Reimbursement",
            inward = "is (partially) reimbursed by",
            outward = "(partially) reimburses",
            editable = false,
        )
        val Related = LinkType("4", "Related", inward = "relates to", outward = "relates to", editable = false)
        val Custom = LinkType("9", "Záloha", inward = "je zálohou na", outward = "má zálohu", editable = true)

        val Czk = Currency(id = "31", code = "CZK", symbol = "Kč")

        fun link(id: String, inward: String, outward: String, type: String) =
            TransactionLink(id = id, linkTypeId = type, inwardJournalId = inward, outwardJournalId = outward, notes = null)

        fun group(id: String, vararg splits: TransactionSplit) =
            TransactionGroup(id = id, title = if (splits.size > 1) "Skupina $id" else null, splits = splits.toList())

        fun split(journalId: String, type: TransactionType, amount: String = "100") = TransactionSplit(
            journalId = journalId,
            type = type,
            date = OffsetDateTime.of(2026, 12, 10, 12, 0, 0, 0, ZoneOffset.ofHours(1)),
            amount = BigDecimal(amount),
            currency = Czk,
            foreignAmount = null,
            foreignCurrency = null,
            description = "Popis $journalId",
            sourceId = null,
            sourceName = null,
            sourceType = null,
            destinationId = null,
            destinationName = null,
            destinationType = null,
            categoryId = null,
            categoryName = null,
            budgetId = null,
            budgetName = null,
            subscriptionId = null,
            subscriptionName = null,
            tags = emptyList(),
            notes = null,
            reconciled = false,
            hasAttachments = false,
            order = journalId.last().digitToInt(),
        )
    }
}
