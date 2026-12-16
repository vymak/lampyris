package cz.vymak.lampyris.ui.statements

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.imap.ImapAccount
import cz.vymak.lampyris.data.imap.ImapError
import cz.vymak.lampyris.data.imap.ImapException
import cz.vymak.lampyris.data.imap.MailImportSetup
import cz.vymak.lampyris.data.imap.MailImportStore
import cz.vymak.lampyris.data.imap.MailProvider
import cz.vymak.lampyris.data.imap.MailboxClient
import cz.vymak.lampyris.data.imap.MailboxInfo
import cz.vymak.lampyris.data.imap.MailboxSettings
import cz.vymak.lampyris.statements.mail.CardPayments
import cz.vymak.lampyris.statements.mail.MailRule
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/** The mailbox as typed. [toString] leaves the password out. */
@Immutable
data class MailboxForm(
    val provider: MailProvider = MailProvider.GMAIL,
    val host: String = MailProvider.GMAIL.host,
    val port: String = MailboxSettings.PORT_TLS.toString(),
    val startTls: Boolean = false,
    val user: String = "",
    val password: String = "",
    /** The stored mailbox that has a password: it stays when the field is left empty, but only for this mailbox. */
    val saved: MailboxSettings? = null,
    val markSeen: Boolean = false,
    val move: Boolean = false,
    val moveTo: String = "",
    val sinceDays: String = MailboxSettings.DEFAULT_SINCE_DAYS.toString(),
) {
    /** The stored password belongs to the server and the user in the form: it is never sent to another one. */
    val hasPassword: Boolean
        get() = saved != null && host.trim().equals(saved.host, ignoreCase = true) && port.toIntOrNull() == saved.port &&
            user.trim().equals(saved.user, ignoreCase = true)

    @get:StringRes
    val hostError: Int? get() = R.string.imap_error_host_required.takeIf { host.isBlank() }

    @get:StringRes
    val portError: Int? get() = R.string.imap_error_port.takeIf { port.toIntOrNull() !in 1..65535 }

    @get:StringRes
    val userError: Int? get() = R.string.imap_error_user_required.takeIf { user.isBlank() }

    @get:StringRes
    val passwordError: Int? get() = R.string.imap_error_password_required.takeIf { password.isEmpty() && !hasPassword }

    @get:StringRes
    val moveError: Int? get() = R.string.imap_error_folder_required.takeIf { move && moveTo.isBlank() }

    @get:StringRes
    val sinceError: Int?
        get() = R.string.imap_error_since.takeIf { sinceDays.toIntOrNull() !in 1..MailboxSettings.MAX_SINCE_DAYS }

    val isValid: Boolean
        get() = provider.supported &&
            listOf(hostError, portError, userError, passwordError, moveError, sinceError).all { it == null }

    /** Known providers fill in their server; another server starts empty. */
    fun with(provider: MailProvider) = copy(
        provider = provider,
        host = provider.host,
        port = MailboxSettings.PORT_TLS.toString(),
        startTls = false,
    )

    /** The usual port follows the kind of encryption unless another one was typed. */
    fun withStartTls(startTls: Boolean): MailboxForm {
        val usual = setOf(MailboxSettings.PORT_TLS.toString(), MailboxSettings.PORT_STARTTLS.toString())
        val port = if (startTls) MailboxSettings.PORT_STARTTLS else MailboxSettings.PORT_TLS
        return copy(startTls = startTls, port = if (this.port in usual) port.toString() else this.port)
    }

    fun toSettings() = MailboxSettings(
        provider = provider,
        host = host.trim(),
        port = port.toInt(),
        startTls = startTls,
        user = user.trim(),
        markSeen = markSeen,
        moveTo = moveTo.trim().takeIf { move },
        sinceDays = sinceDays.toInt(),
    )

    override fun toString(): String = "MailboxForm(provider=$provider)"

    companion object {
        fun of(settings: MailboxSettings, hasPassword: Boolean) = MailboxForm(
            provider = settings.provider,
            host = settings.host,
            port = settings.port.toString(),
            startTls = settings.startTls,
            user = settings.user,
            saved = settings.takeIf { hasPassword },
            markSeen = settings.markSeen,
            move = settings.moveTo != null,
            moveTo = settings.moveTo.orEmpty(),
            sinceDays = settings.sinceDays.toString(),
        )
    }
}

/** A rule as typed. [toString] leaves the ZIP password out. */
@Immutable
data class RuleForm(
    val rule: MailRule,
    val isNew: Boolean,
    /** "" keeps a stored one; see [removeZipPassword]. */
    val zipPassword: String = "",
    val removeZipPassword: Boolean = false,
) {
    @get:StringRes
    val fromError: Int? get() = R.string.imap_rule_error_from.takeIf { rule.from.isBlank() }

    @get:StringRes
    val typesError: Int?
        get() = R.string.imap_rule_error_types
            .takeIf { rule.extensions.isEmpty() && rule.cardPayments == CardPayments.OFF }

    val isValid: Boolean get() = fromError == null && typesError == null

    override fun toString(): String = "RuleForm(id=${rule.id}, isNew=$isNew)"
}

sealed interface MailTest {
    data object Running : MailTest
    data class Ok(val folders: Int) : MailTest
    data class Failed(val error: ImapError) : MailTest
}

@Immutable
data class MailSettingsUiState(
    /** Null while loading. */
    val setup: MailImportSetup? = null,
    /** The open mailbox sheet. */
    val mailbox: MailboxForm? = null,
    /** The open rule sheet. */
    val rule: RuleForm? = null,
    /** Show what is missing in the open sheet. */
    val submitted: Boolean = false,
    val test: MailTest? = null,
    /** Reading payment e-mails with the AI is set up and agreed to. */
    val aiReady: Boolean = false,
)

/** Settings → E-mailové výpisy: the mailbox, the rules per bank and a connection test. */
class MailSettingsViewModel(
    private val store: MailImportStore,
    private val client: MailboxClient,
    aiReady: kotlinx.coroutines.flow.Flow<Boolean>,
) : ViewModel() {

    private val _state = MutableStateFlow(MailSettingsUiState())
    val state: StateFlow<MailSettingsUiState> = _state.asStateFlow()

    private var testJob: Job? = null

    /** What the last successful test of the open sheet found, saved with the mailbox. */
    private var tested: Pair<MailboxSettings, MailboxInfo>? = null

    init {
        viewModelScope.launch { store.setup.collect { setup -> _state.update { it.copy(setup = setup) } } }
        viewModelScope.launch { aiReady.collect { ready -> _state.update { it.copy(aiReady = ready) } } }
    }

    /** Runs [block]; a failed storage or Keystore is shown instead of crashing the app. */
    private fun launchStored(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: ImapException) {
                _state.update { it.copy(test = MailTest.Failed(e.error)) }
            }
        }
    }

    // ---- Mailbox ----

    fun openMailbox() {
        launchStored {
            val settings = _state.value.setup?.mailbox
            val form = if (settings == null) {
                MailboxForm()
            } else {
                MailboxForm.of(settings, hasPassword = !store.secrets()?.password.isNullOrEmpty())
            }
            _state.update { it.copy(mailbox = form, submitted = false, test = null) }
        }
    }

    fun changeMailbox(change: (MailboxForm) -> MailboxForm) {
        testJob?.cancel()
        _state.update { it.copy(mailbox = it.mailbox?.let(change), test = null) }
    }

    fun closeSheets() {
        testJob?.cancel()
        tested = null
        _state.update { it.copy(mailbox = null, rule = null, submitted = false, test = null) }
    }

    /** Signs in with what is typed; nothing is saved. */
    fun test() {
        val form = _state.value.mailbox ?: return
        _state.update { it.copy(submitted = true) }
        if (!form.isValid) return
        testJob?.cancel()
        _state.update { it.copy(test = MailTest.Running) }
        testJob = viewModelScope.launch {
            val settings = form.toSettings()
            val result = try {
                val password = form.password.ifEmpty { store.secrets()?.password.orEmpty() }
                val info = client.test(
                    ImapAccount(settings.host, settings.port, settings.startTls, settings.user, password),
                )
                tested = settings to info
                MailTest.Ok(info.folders.size)
            } catch (e: ImapException) {
                MailTest.Failed(e.error)
            }
            _state.update { it.copy(test = result) }
        }
    }

    fun saveMailbox() {
        val form = _state.value.mailbox ?: return
        _state.update { it.copy(submitted = true) }
        if (!form.isValid) return
        launchStored {
            val settings = form.toSettings()
            store.saveMailbox(settings, form.password.takeIf { it.isNotEmpty() })
            tested?.takeIf { (mailbox, _) -> settings.isSameAs(mailbox) }
                ?.let { (_, info) -> store.setServerInfo(info.keywords, info.folders) }
            closeSheets()
        }
    }

    /** Forgets the mailbox, the rules and the passwords; the e-mails stay as they are. */
    fun removeMailbox() {
        launchStored { store.clear() }
    }

    // ---- Rules ----

    fun openRule(rule: MailRule?) = _state.update {
        val form = if (rule != null) {
            RuleForm(rule, isNew = false)
        } else {
            RuleForm(MailRule(id = UUID.randomUUID().toString(), from = ""), isNew = true)
        }
        it.copy(rule = form, submitted = false, test = null)
    }

    fun changeRule(change: (RuleForm) -> RuleForm) = _state.update { it.copy(rule = it.rule?.let(change)) }

    fun saveRule() {
        val form = _state.value.rule ?: return
        _state.update { it.copy(submitted = true) }
        if (!form.isValid) return
        launchStored {
            val password = form.zipPassword.ifEmpty { if (form.removeZipPassword) "" else null }
            store.saveRule(form.rule, password)
            closeSheets()
        }
    }

    fun removeRule() {
        val rule = _state.value.rule?.rule ?: return
        launchStored {
            store.removeRule(rule.id)
            closeSheets()
        }
    }
}
