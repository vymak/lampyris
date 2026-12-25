package cz.vymak.lampyris.ui.statements

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.imap.AckResult
import cz.vymak.lampyris.data.imap.ImapAccount
import cz.vymak.lampyris.data.imap.ImapError
import cz.vymak.lampyris.data.imap.ImapException
import cz.vymak.lampyris.data.imap.MailImportStore
import cz.vymak.lampyris.data.imap.MailSecrets
import cz.vymak.lampyris.data.imap.MailboxClient
import cz.vymak.lampyris.data.imap.MailboxSettings
import cz.vymak.lampyris.data.imap.ScanResult
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ai.AiException
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.refusedByRestore
import cz.vymak.lampyris.domain.writeOutcomeUnknown
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.statements.AccountNumbers
import cz.vymak.lampyris.statements.Duplicate
import cz.vymak.lampyris.statements.DuplicateReason
import cz.vymak.lampyris.statements.ImportData
import cz.vymak.lampyris.statements.ImportPlan
import cz.vymak.lampyris.statements.ImportRow
import cz.vymak.lampyris.statements.RowResult
import cz.vymak.lampyris.statements.StatementException
import cz.vymak.lampyris.statements.StatementParser
import cz.vymak.lampyris.statements.mail.AiCardMail
import cz.vymak.lampyris.statements.mail.AiMailReader
import cz.vymak.lampyris.statements.mail.AiReadException
import cz.vymak.lampyris.statements.mail.EmailBatch
import cz.vymak.lampyris.statements.mail.EmailFiles
import cz.vymak.lampyris.statements.mail.RowId
import cz.vymak.lampyris.statements.mail.statementProblem
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.reconcile.balanceAt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId

/** A file the user picked, read into memory. */
class PickedFile(val name: String, val bytes: ByteArray)

/**
 * The statement import: one file from the phone, or the statements found in the mailbox. Every file is planned against
 * the target account's transactions, reviewed, and written only after the user's confirmation, one transaction at a
 * time. The review does not reload on data changes, that would lose the user's work: only its rows are compared with what
 * was written meanwhile ([compareAgain]). An account created from it ([onAccountCreated]) loads the accounts again and keeps
 * the files.
 */
class StatementImportViewModel internal constructor(
    private val repository: FireflyRepository,
    private val data: ImportData,
    private val ai: AiRepository,
    private val mailStore: MailImportStore,
    private val mailbox: MailboxClient,
    /** A UI text for a failed AI call. */
    private val aiErrorText: (Throwable) -> String,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val _state = MutableStateFlow(StatementImportUiState())
    val state: StateFlow<StatementImportUiState> = _state.asStateFlow()

    private var planJob: Job? = null
    private var sourceJob: Job? = null
    private var aiJob: Job? = null
    private var compareJob: Job? = null

    /** Changes of the data so far. */
    private val changes = MutableStateFlow(0)

    /**
     * Other writes of the app, such as a payment by hand over the review, may be one of its rows. Each is counted first: a
     * plan that is just being finished is either planned again or already there to be compared.
     */
    val changeGate = ChangeGate(viewModelScope, repository.changes.onEach { changes.update { it + 1 } }) {
        // The writes of a running import come here too; it looks again itself when there were others.
        if (_state.value.progress == null) compareAgain()
    }

    init {
        loadAccounts()
        viewModelScope.launch {
            ai.settings.collect { settings ->
                _state.update { it.copy(aiReady = settings.isReady, aiConsent = settings.importConsentGiven) }
            }
        }
    }

    private fun updateDerived(change: (StatementImportUiState) -> StatementImportUiState) =
        _state.update { change(it).derived() }

    private fun updateFile(key: String, change: (ReviewFile) -> ReviewFile) =
        updateDerived { s -> s.copy(files = s.files.map { if (it.key == key) change(it) else it }) }

    fun loadAccounts() = loadAccounts(createdFor = null, createdId = null)

    /**
     * The account the user created for [file] because there was none. Every statement is looked for by its number again;
     * that file gets the new account even when the number differs or was left out, it can still be changed.
     */
    fun onAccountCreated(file: String?, accountId: String) = loadAccounts(createdFor = file, createdId = accountId)

    private fun loadAccounts(createdFor: String?, createdId: String?) {
        viewModelScope.launch {
            _state.update { it.copy(accountsError = null) }
            try {
                val own = repository.accounts(AccountListType.ASSET)
                val accounts = own.filter { it.active }
                updateDerived { s ->
                    val files = s.files.map { f ->
                        val found = f.matchedWith(accounts)
                        val usable = found.key == createdFor && found.statement != null && found.accountId == null &&
                            accounts.any { it.id == createdId }
                        if (usable) found.withAccount(createdId, matched = false) else found
                    }
                    s.copy(accounts = accounts, ownAccounts = own, files = files)
                }
                planAll()
            } catch (e: FireflyException) {
                _state.update { it.copy(accountsError = e) }
            }
        }
    }

    /** Preselects the account named in the statement, unless one is chosen already. */
    private fun ReviewFile.matchedWith(accounts: List<Account>?): ReviewFile {
        if (statement == null || accountId != null || accounts == null) return this
        return AccountNumbers.find(statement, accounts)?.let { withAccount(it.id, matched = true) } ?: this
    }

    // ---- Where the statements come from ----

    private fun reset(mail: MailSync?) {
        sourceJob?.cancel()
        planJob?.cancel()
        aiJob?.cancel()
        compareJob?.cancel()
        _state.update {
            StatementImportUiState(
                accounts = it.accounts,
                ownAccounts = it.ownAccounts,
                accountsError = it.accountsError,
                mail = mail,
                aiReady = it.aiReady,
                aiConsent = it.aiConsent,
            )
        }
    }

    /** Back to the start: no file, no e-mails. */
    fun close() {
        if (!_state.value.isBusy) reset(mail = null)
    }

    /** [read] throws [IOException] when the file cannot be read. */
    fun openFile(read: suspend () -> PickedFile) {
        if (_state.value.isBusy) return
        reset(mail = null)
        _state.update { it.copy(reading = true) }
        sourceJob = viewModelScope.launch {
            try {
                val file = read()
                val parsed = withContext(worker) { StatementParser.parse(file.bytes) }
                val review = ReviewFile(
                    key = FILE_KEY,
                    name = file.name,
                    encoding = parsed.encoding,
                    statement = parsed.statement,
                )
                updateDerived { it.copy(reading = false, files = listOf(review.matchedWith(it.accounts))) }
                planAll()
            } catch (e: StatementException) {
                _state.update { it.copy(reading = false, readError = statementProblem(e)) }
            } catch (_: IOException) {
                _state.update { it.copy(reading = false, readError = AppTexts.string(R.string.import_error_read)) }
            }
        }
    }

    /** Looks for statements in the mailbox (again). */
    fun syncMail() {
        if (_state.value.isBusy) return
        reset(mail = MailSync())
        sourceJob = viewModelScope.launch {
            try {
                scan()
            } catch (e: ImapException) {
                updateMail { it.copy(phase = MailPhase.Failed(e.error)) }
            }
        }
    }

    private fun updateMail(change: (MailSync) -> MailSync) = _state.update { s -> s.copy(mail = s.mail?.let(change)) }

    private suspend fun scan() {
        val setup = mailStore.setup.first()
        val settings = setup.mailbox ?: throw ImapException(ImapError.NO_PASSWORD)
        val secrets = mailStore.secrets()
        val scan = mailbox.scan(account(settings, secrets), setup.rules, mailStore.processedIds(), settings.sinceDays)
        rememberServer(scan.keywords)
        val reader = aiReader()
        val files = scan.messages.flatMap { message ->
            val rule = setup.rules.first { it.id == message.ruleId }
            withContext(worker) { EmailFiles.of(message, rule, secrets?.zip?.get(rule.id), reader) }
        }
        updateDerived { s ->
            s.copy(
                mail = MailSync(phase = MailPhase.Ready(scan), messages = scan.messages),
                files = files.map { file ->
                    ReviewFile(
                        key = file.key,
                        name = file.name,
                        messageKey = file.messageKey,
                        archive = file.archive,
                        encoding = file.encoding,
                        statement = file.statement,
                        problem = file.problem,
                    ).matchedWith(s.accounts)
                },
            )
        }
        planAll()
    }

    /** Only shown in the settings: a failure does not matter here. */
    private suspend fun rememberServer(keywords: Boolean) {
        try {
            mailStore.setServerInfo(keywords)
        } catch (_: ImapException) {
            // The next sync says it again.
        }
    }

    private fun account(settings: MailboxSettings, secrets: MailSecrets?) = ImapAccount(
        host = settings.host,
        port = settings.port,
        startTls = settings.startTls,
        user = settings.user,
        password = secrets?.password.orEmpty(),
    )

    /** Reads payment e-mails with the AI; null when it is not set up or the user did not agree. */
    private suspend fun aiReader(): AiMailReader? {
        val settings = ai.settings.first()
        if (!settings.isReady || !settings.mailConsentGiven) return null
        // A used up quota or a refused key fails the same way for every e-mail: ask Google once, not twenty times.
        var down: String? = null
        return { text, message ->
            down?.let { throw AiReadException(it) }
            updateMail { it.copy(phase = MailPhase.Scanning(readingWithAi = true)) }
            try {
                val sent = message.date?.atZoneSameInstant(ZoneId.systemDefault())?.toLocalDateTime() ?: LocalDateTime.now()
                AiCardMail.statements(ai.readMailPayments(text), text, sent)
            } catch (e: AiException) {
                val shown = aiErrorText(e)
                if (e !is AiException.Unreadable && e !is AiException.Blocked) down = shown
                throw AiReadException(shown)
            }
        }
    }

    // ---- Planning ----

    /** Plans the files one at a time: each loads the account's transactions around its period. */
    private fun planAll() {
        if (planJob?.isActive == true) return
        planJob = viewModelScope.launch {
            while (true) {
                val state = _state.value
                val file = state.files.firstOrNull { it.needsPlan && it.contextError == null } ?: break
                val account = state.account(file.accountId) ?: break
                plan(file, account, state.ownAccounts)
            }
        }
    }

    private suspend fun plan(file: ReviewFile, account: Account, ownAccounts: List<Account>) {
        val statement = file.statement ?: return
        val before = changes.value
        val result = try {
            val context = data.context(account, ownAccounts, statement)
            val rows = withContext(worker) { ImportPlan.plan(statement.rows, context) }
            file.copy(
                plannedFor = account.id,
                rows = rows,
                budgets = context.budgets.filter { it.id != null },
                liabilities = context.liabilities,
                knownGroups = context.existing.map { it.id }.toSet(),
            )
        } catch (e: FireflyException) {
            file.copy(contextError = e)
        }
        // It may not have what was written meanwhile: the same file again.
        if (changes.value != before) return
        updateDerived { s ->
            val files = s.files.map { current ->
                // The user may have chosen another account meanwhile.
                if (current.key == file.key && current.accountId == account.id) result.copy(filter = current.filter) else current
            }
            s.copy(files = if (s.mail == null) files else files.settled())
        }
    }

    /** Every transaction in Firefly III stands for one payment of the whole sync, not of each file. */
    private fun List<ReviewFile>.settled(): List<ReviewFile> =
        zip(EmailBatch.settle(map { it.planned() })) { file, settled -> settled.rows?.let { file.copy(rows = it) } ?: file }

    /**
     * Compares the planned files with the transactions once more: one written over the review may be one of the rows, and the
     * import would store it a second time.
     */
    fun compareAgain() {
        compareJob?.cancel()
        val open = _state.value.files.filter { it.isPlanned }
        _state.update { it.copy(comparing = open.isNotEmpty(), compareError = null) }
        if (open.isEmpty()) return
        compareJob = viewModelScope.launch {
            try {
                val stored = HashMap<Pair<String, String?>, List<TransactionGroup>>()
                for (file in open) {
                    val account = _state.value.account(file.accountId) ?: continue
                    stored[file.key to file.accountId] = data.stored(account, file.statement ?: continue)
                }
                updateDerived { s -> s.copy(files = s.comparedWith(stored), comparing = false) }
            } catch (e: FireflyException) {
                _state.update { it.copy(comparing = false, compareError = e) }
            }
        }
    }

    /** The files after a look at the [stored] transactions, by the key of the file and its account. */
    private fun StatementImportUiState.comparedWith(stored: Map<Pair<String, String?>, List<TransactionGroup>>): List<ReviewFile> {
        // One that only a row of another file was taken for may be this one's: settled() decides between them.
        val imported = files.flatMap { it.rows.orEmpty() }.mapNotNull { it.duplicate }
            .filter { it.reason == DuplicateReason.IMPORTED }.map { it.group.id }
        val compared = files.map { file ->
            val groups = stored[file.key to file.accountId]
            val rows = file.rows
            // The user may have chosen another account meanwhile.
            if (groups == null || rows == null || file.accountId == null || !file.isPlanned) return@map file
            file.copy(
                rows = ImportPlan.withStored(rows, file.accountId, groups, file.knownGroups + imported),
                knownGroups = file.knownGroups + groups.map { it.id },
            )
        }
        // Nothing new for any row, something else has changed: no other row gets a transaction that an imported one was not.
        if (mail == null || compared.zip(files).all { (new, old) -> new.rows === old.rows }) return compared
        // Where nothing was found the user has decided about the tick.
        return compared.settled().zip(files) { file, reviewed ->
            file.copy(
                rows = file.rows?.zip(reviewed.rows.orEmpty()) { row, old ->
                    val same = row.duplicate?.group?.id == old.duplicate?.group?.id && row.nearMatch?.id == old.nearMatch?.id
                    if (same) row.copy(selected = old.selected) else row
                },
            )
        }
    }

    fun retryPlan(file: String) {
        updateFile(file) { it.copy(contextError = null, plannedFor = null) }
        planAll()
    }

    fun setAccount(file: String, accountId: String) {
        if (_state.value.isBusy) return
        updateFile(file) { if (it.accountId == accountId) it else it.withAccount(accountId, matched = false) }
        planAll()
    }

    // ---- The review ----

    fun setFilter(file: String, filter: RowFilter) = updateFile(file) { it.copy(filter = filter) }

    fun toggle(file: String, row: String, selected: Boolean) = updateDerived { s ->
        val id = RowId(file, row)
        val canTakeOver = s.files.firstOrNull { it.key == file }?.shown?.firstOrNull { it.key == row }?.canTakeOver == true
        s.copy(
            takenOver = when {
                selected && canTakeOver -> s.takenOver + id
                !selected -> s.takenOver - id
                else -> s.takenOver
            },
            files = s.files.map { if (it.key == file) it.withRow(row) { r -> r.copy(selected = selected) } else it },
        )
    }

    fun toggleAll(file: String, selected: Boolean) = updateDerived { s ->
        s.copy(
            // Cleared, the payments taken over from a statement go back to it.
            takenOver = if (selected) s.takenOver else s.takenOver.filterNot { it.file == file }.toSet(),
            files = s.files.map { f ->
                if (f.key != file) return@map f
                f.copy(
                    rows = f.rows?.map { row ->
                        // What the plan left for the user to decide needs its own tick.
                        val plain = row.isPlain && RowId(file, row.key) !in s.repeats
                        if (!selected) row.copy(selected = false) else if (plain) row.copy(selected = true) else row
                    },
                )
            },
        )
    }

    /** [change] gets the stored row, so nothing that only the view adds is written back. */
    fun edit(file: String, row: String, change: (ImportRow) -> ImportRow) = updateFile(file) { f ->
        f.withRow(row) { stored -> change(stored).let { if (it == stored) stored else it.copy(isEdited = true) } }
    }

    suspend fun categoryNames(): List<Suggestion> = suggestions { repository.autocompleteCategories("") }

    suspend fun counterparties(query: String, income: Boolean): List<Suggestion> = suggestions {
        repository.autocompleteAccounts(query, listOf(if (income) "Revenue account" else "Expense account"))
            .map { Suggestion(it.id, it.name) }
    }

    /** Suggestions are optional: without them the field is typed by hand. */
    private suspend fun suggestions(load: suspend () -> List<Suggestion>): List<Suggestion> = try {
        load()
    } catch (_: FireflyException) {
        emptyList()
    }

    // ---- AI categories ----

    /** Asks for the consent first: [StatementImportUiState.aiConsent] says whether it was given. */
    fun agreeAndFillWithAi() {
        viewModelScope.launch {
            try {
                ai.setImportConsent(true)
                fillWithAi()
            } catch (e: AiException) {
                _state.update { it.copy(aiResult = AiFillResult.Failed(e)) }
            }
        }
    }

    fun fillWithAi() {
        if (_state.value.isBusy) return
        _state.update { it.copy(aiBusy = true, aiResult = null) }
        aiJob = viewModelScope.launch {
            val rows = _state.value.files.flatMap { file -> file.shown.map { RowId(file.key, it.key) to it } }
            var categories = 0
            var budgets = 0
            val result = try {
                data.chooseCategories(rows) { choices ->
                    updateDerived { s ->
                        s.copy(
                            files = s.files.map { file ->
                                file.copy(
                                    rows = file.rows?.map { row ->
                                        val choice = choices[RowId(file.key, row.key)] ?: return@map row
                                        row.withAiChoice(choice.category, choice.budget)
                                    },
                                )
                            },
                        )
                    }
                    val before = rows.toMap()
                    for ((id, choice) in choices) {
                        val row = before.getValue(id)
                        val filled = row.withAiChoice(choice.category, choice.budget)
                        if (filled.categoryName != row.categoryName) categories++
                        if (filled.budget != row.budget) budgets++
                    }
                }
                AiFillResult.Done(categories, budgets)
            } catch (e: AiException) {
                AiFillResult.Failed(e)
            } catch (e: FireflyException) {
                AiFillResult.Failed(e)
            } catch (e: CancellationException) {
                throw e
            }
            _state.update { it.copy(aiBusy = false, aiResult = result) }
        }
    }

    // ---- Writing ----

    /** Writes the selected rows of [only], or of every file. Call after the user's confirmation. */
    fun import(only: String?) {
        val start = _state.value
        val chosen = start.selected(only)
        if (!start.canImport || chosen.isEmpty()) return
        val before = changes.value
        _state.update {
            it.copy(
                progress = ImportProgress(0, chosen.size),
                summary = null,
                balance = null,
                mail = it.mail?.copy(outcome = null),
                files = it.files.map { f -> if (only == null || f.key == only) f.copy(rowErrors = emptyMap()) else f },
            )
        }
        viewModelScope.launch {
            /** Rows of files that could not be checked: not written again blindly. */
            val blocked = mutableSetOf<RowId>()
            // An earlier write may have been stored long after its answer was given up.
            for ((file, rows) in chosen.groupBy({ it.first }, { it.second })) {
                val open = rows.filter { it.key in file.uncertain }
                if (open.isNotEmpty() && !resolveUnknown(file.key, open)) {
                    val keys = rows.map { it.key }.toSet()
                    blocked += keys.map { RowId(file.key, it) }
                }
            }
            val unknown = mutableListOf<Pair<String, ImportRow>>()
            /** A backup is being restored: the rows that are left would get the same answer. */
            var refused: RowResult? = null
            /** How many writes were announced as changes of the data. */
            var announced = 0
            chosen.forEachIndexed { i, (file, row) ->
                val account = start.account(file.accountId) ?: return@forEachIndexed
                if (RowId(file.key, row.key) in blocked || isImported(file.key, row.key)) return@forEachIndexed
                val result = refused ?: data.write(row, account)
                if (result.error?.refusedByRestore == true) refused = result
                val group = result.group
                if (group != null || result.error?.writeOutcomeUnknown == true) announced++
                if (group != null) {
                    updateFile(file.key) { it.imported(row.key, Duplicate(group, DuplicateReason.IMPORTED)) }
                } else if (result.error != null) {
                    if (result.error.writeOutcomeUnknown) unknown += file.key to row
                    updateFile(file.key) { it.copy(rowErrors = it.rowErrors + (row.key to result.error)) }
                }
                _state.update { it.copy(progress = ImportProgress(i + 1, chosen.size)) }
            }
            for ((file, rows) in unknown.groupBy({ it.first }, { it.second })) resolveUnknown(file, rows)
            val written = chosen.count { (file, row) -> isImported(file.key, row.key) }
            // The last writes may be announced a moment after they have ended.
            val heard = withTimeoutOrNull(ANNOUNCED_WITHIN_MS) { changes.first { it - before >= announced } }
            // The gate hears of the last one while the import is still running.
            yield()
            _state.update {
                it.copy(progress = null, summary = ImportSummary(only, written, chosen.size - written))
            }
            // More than its own writes: a payment written by hand meanwhile.
            if (heard == null || heard > before + announced) compareAgain()
            if (start.mail == null) checkBalance() else acknowledgeImported(only)
        }
    }

    private fun isImported(file: String, row: String): Boolean =
        _state.value.files.firstOrNull { it.key == file }?.rows?.firstOrNull { it.key == row }
            ?.duplicate?.reason == DuplicateReason.IMPORTED

    private fun ReviewFile.imported(rowKey: String, stored: Duplicate): ReviewFile =
        withRow(rowKey) { it.copy(duplicate = stored, nearMatch = null, selected = false) }
            .copy(
                knownGroups = knownGroups + stored.group.id,
                rowErrors = rowErrors - rowKey,
                uncertain = uncertain - rowKey,
            )

    /**
     * Writes whose answer got lost (a timeout, a proxy error) may have been stored. They are looked up among the
     * transactions that were not there before. The others are unticked and stay uncertain: a slow server may still
     * store them, so a second try is the user's choice and looks again first. False when the lookup failed.
     */
    private suspend fun resolveUnknown(fileKey: String, rows: List<ImportRow>): Boolean {
        val state = _state.value
        val file = state.files.firstOrNull { it.key == fileKey } ?: return false
        val account = state.account(file.accountId) ?: return false
        val statement = file.statement ?: return false
        val keys = rows.map { it.key }.toSet()
        return try {
            val context = data.context(account, state.ownAccounts, statement)
            // What this sync has stored, in any file, is no lost write either.
            val known = file.knownGroups + state.files.flatMap { it.rows.orEmpty() }.mapNotNull { it.duplicate?.group?.id }
            val new = context.existing.filter { it.id !in known }
            val found = ImportPlan.plan(rows.map { it.row }, context.copy(existing = new)).associateBy { it.key }
            updateFile(fileKey) { current ->
                rows.fold(current.uncertain(keys)) { f, row ->
                    val stored = found[row.key]?.duplicate ?: return@fold f
                    f.imported(row.key, stored.copy(reason = DuplicateReason.IMPORTED))
                }
            }
            true
        } catch (_: FireflyException) {
            updateFile(fileKey) { it.uncertain(keys) }
            false
        }
    }

    private fun ReviewFile.uncertain(keys: Set<String>) = copy(
        uncertain = uncertain + keys,
        rows = rows?.map { if (it.key in keys) it.copy(selected = false) else it },
    )

    private suspend fun checkBalance() {
        val file = _state.value.files.singleOrNull() ?: return
        val statement = file.statement ?: return
        val closing = statement.closingBalance ?: return
        try {
            val account = repository.account(file.accountId ?: return)
            // The balance of the statement's last day, not today's: later payments are no difference.
            val stored = repository.balanceAt(account.id, statement.end) ?: return
            _state.update { it.copy(balance = BalanceCheck(stored - account.virtualBalance, closing, account, Period(statement.start, statement.end))) }
        } catch (_: FireflyException) {
            // Only a hint.
        }
    }

    // ---- Marking e-mails ----

    private suspend fun acknowledgeImported(only: String?) {
        val state = _state.value
        // An import of one file touches only its own e-mail.
        val message = only?.let { key -> state.files.firstOrNull { it.key == key }?.messageKey }
        val done = state.processedMessages.filter { message == null || it == message }
        if (done.isEmpty()) {
            updateMail { it.copy(outcome = AckOutcome(kept = it.open.size)) }
        } else {
            acknowledge(done)
        }
    }

    /** Marks e-mails with nothing left to import. */
    fun markProcessed() {
        if (_state.value.isBusy) return
        viewModelScope.launch { acknowledge(_state.value.processedMessages) }
    }

    /** Marks an e-mail without importing it, after the user's confirmation. */
    fun skip(message: String) {
        if (_state.value.isBusy) return
        viewModelScope.launch { acknowledge(listOf(message)) }
    }

    private suspend fun acknowledge(keys: List<String>) {
        val messages = _state.value.mail?.open.orEmpty().filter { it.trackingId in keys }
        if (messages.isEmpty()) return
        updateMail { it.copy(acknowledging = true, outcome = null) }
        val outcome = try {
            val settings = mailStore.setup.first().mailbox ?: throw ImapException(ImapError.NO_PASSWORD)
            val account = account(settings, mailStore.secrets())
            val result: AckResult = mailbox.acknowledge(account, messages, settings.markSeen, settings.moveTo)
            if (!result.keywords) mailStore.rememberProcessed(result.marked)
            updateMail { it.copy(acknowledged = it.acknowledged + result.marked) }
            AckOutcome(
                done = result.marked.size,
                local = !result.keywords,
                kept = _state.value.mail?.open.orEmpty().size,
            )
        } catch (e: ImapException) {
            AckOutcome(error = e.error)
        }
        updateMail { it.copy(acknowledging = false, outcome = outcome) }
    }

    private companion object {
        const val FILE_KEY = "file"
        const val ANNOUNCED_WITHIN_MS = 1_000L
    }
}

/** Why a scan found no statement: a string resource and its arguments; null when there is nothing to add. */
internal fun emptyScanReason(scan: ScanResult): Pair<Int, List<Any>>? {
    val stats = scan.stats
    val unprocessed = stats.matched - stats.processed
    return when {
        stats.searched == 0 ->
            if (scan.folderErrors.isEmpty()) R.string.imap_sync_none_empty to emptyList() else null
        stats.matched == 0 -> R.string.imap_sync_none_no_match to listOf(stats.searched)
        unprocessed == 0 -> R.string.imap_sync_none_processed to listOf(stats.processed)
        else -> R.string.imap_sync_none_no_attachment to listOf(unprocessed)
    }
}
