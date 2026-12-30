package com.undeadliner.secret.app

import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.undeadliner.secret.approval.Action
import com.undeadliner.secret.approval.AnswerOutcome
import com.undeadliner.secret.approval.Approver
import com.undeadliner.secret.approval.Confirming
import com.undeadliner.secret.device.Cover
import com.undeadliner.secret.device.DeviceKeystore
import com.undeadliner.secret.device.TerminalKeystore
import com.undeadliner.secret.device.TerminalSigner
import com.undeadliner.secret.pairing.ConnectOutcome
import com.undeadliner.secret.pairing.ConnectedDevice
import com.undeadliner.secret.pairing.PhoneKeys
import com.undeadliner.secret.pairing.RequestingPhone
import com.undeadliner.secret.pairing.WayIn
import com.undeadliner.secret.pairing.connectPhone
import com.undeadliner.secret.pairing.requestAccess
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.signin.AgentCode
import com.undeadliner.secret.signin.AgentWish
import com.undeadliner.secret.signin.NewComputer
import com.undeadliner.secret.signin.SignInOutcome
import com.undeadliner.secret.vault.OpenedEntry
import com.undeadliner.secret.vault.OpenedVault
import com.undeadliner.secret.vault.Plan
import com.undeadliner.secret.vault.RemoteVault
import com.undeadliner.secret.vault.SignInNeeded
import com.undeadliner.secret.vault.StoredKey
import com.undeadliner.secret.vault.UpdateOutcome
import com.undeadliner.secret.vault.openRemoteVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val POLL_MS = 2_000L
private const val ASKS_POLL_MS = 5_000L
private const val CLOSED_MS = 1_000L
private const val OPENING_MS = 2 * 60_000L

/** The owner came for the requests: by the notification, or back to where the vault has locked. */
enum class Call { None, Looking, Ready }

/** What the application is doing now. The vault key lives here, from the fingerprint to the lock. */
class AppModel(private val graph: Graph) : ViewModel() {
    private val current = MutableStateFlow<AppState>(AppState.Starting)
    private val isVisible = MutableStateFlow(false)
    private val clock = LockClock(SystemClock::elapsedRealtime)

    /** One conversation with the server at a time. */
    private val conversation = Mutex()
    private var opened: OpenSession? = null
    private var asking: Job? = null
    private var locking: Job? = null
    private var attending: Job? = null
    private val requests = MutableStateFlow<RequestDesk?>(null)
    private val called = MutableStateFlow(Call.None)
    private val pass = UnlockPass(SystemClock::elapsedRealtime)
    private var isAtRequests = false

    /** The sign-in page of a program is open above the application; its answer still has to be sealed. */
    private val isLettingIn = MutableStateFlow(false)

    val state: StateFlow<AppState> = current.asStateFlow()

    /** The requests of the open vault, `null` while it is locked. */
    val desk: StateFlow<RequestDesk?> = requests.asStateFlow()

    val call: StateFlow<Call> = called.asStateFlow()

    /** A computer that wants into the terminal. It needs no open vault. */
    val terminal: TerminalDesk = TerminalDesk(graph, viewModelScope, TerminalAround())

    init {
        viewModelScope.launch {
            if (graph.files.device() == null) signInAndAsk() else current.value = AppState.Locked()
        }
    }

    /* Connecting */

    /** The usual way in: the sign-in, and then a computer that already opens the vault. */
    fun signInAndAsk(): Unit = connecting {
        requestAccess(graph.transport, requestingPhone, Build.MODEL)
    }

    /** The other ways: the code and the recovery key. */
    fun connect(way: WayIn): Unit = connecting {
        connectPhone(way, graph.transport, phoneKeys, Build.MODEL).also {
            if (it is ConnectOutcome.Connected) requestingPhone.dropPending()
        }
    }

    private fun connecting(work: suspend () -> ConnectOutcome): Unit = ask {
        val outcome = if (graph.front.hasScreenLock()) attempt { signedIn { connectBy(work) } } else Attempt.Failed(Notice.NoScreenLock)
        when (outcome) {
            is Attempt.Failed -> {
                /* The screen lock was removed while the phone waited: the next try needs a new key. */
                if (outcome.notice == Notice.KeyLost) {
                    requestingPhone.dropPending()
                }
                current.value = AppState.Connect(notice = outcome.notice)
            }
            is Attempt.Done -> show(outcome.value)
        }
    }

    fun cancelConnecting() {
        asking?.cancel()
        current.value = AppState.Connect()
    }

    private suspend fun connectBy(work: suspend () -> ConnectOutcome): ConnectOutcome {
        current.value = AppState.Connect(ConnectStep.Connecting)
        return withContext(Dispatchers.Default) { work() }
    }

    private fun show(outcome: ConnectOutcome) = when (outcome) {
        is ConnectOutcome.Failed -> current.value = AppState.Connect(notice = noticeOf(outcome.why))
        is ConnectOutcome.Connected -> {
            opened = OpenSession(outcome.device, outcome.vaultKey, graph)
            current.value = outcome.run { AppState.Open(vault.entries, vault.remote.devicesBeside(device), Sync.Live, System.currentTimeMillis()) }
            attend()
        }
    }

    private val phoneKeys = object : PhoneKeys {
        override suspend fun create(keyId: String) = DeviceKeystore.create(keyId)
        override suspend fun askOwner(): Boolean = withContext(Dispatchers.Main) { graph.front.askOwner() }
        override suspend fun remember(device: ConnectedDevice, answer: RemoteVault) {
            graph.files.saveAnswer(answer)
            graph.files.saveDevice(device)
        }

        override suspend fun forget(keyId: String) {
            DeviceKeystore.forget(keyId)
            graph.files.forgetVault()
        }
    }

    private val requestingPhone = object : RequestingPhone {
        override suspend fun pending(): String? = graph.files.pending()
        override suspend fun keepPending(keyId: String): Unit = graph.files.savePending(keyId)
        override suspend fun dropPending() {
            graph.files.pending()?.let(DeviceKeystore::forget)
            graph.files.forgetPending()
        }

        override suspend fun create(keyId: String) = DeviceKeystore.create(keyId)
        override suspend fun load(keyId: String) = DeviceKeystore.load(keyId)
        override suspend fun askOwner(): Boolean = phoneKeys.askOwner()
        override suspend fun remember(device: ConnectedDevice, answer: RemoteVault) {
            phoneKeys.remember(device, answer)
            graph.files.forgetPending()
        }

        override suspend fun waiting(fingerprint: String, isOffline: Boolean): Unit = current.update {
            if (it is AppState.Connect && it.step == ConnectStep.Connecting) it.copy(asked = Asked(fingerprint, isOffline)) else it
        }

        /* Every two seconds on the screen, not at all behind it, at once on the way back. */
        override suspend fun nextPoll() {
            withTimeoutOrNull(POLL_MS) { isVisible.first { !it } }
            isVisible.first { it }
        }
    }

    /* Signing in */

    /** Does the [work] with a sign-in, asking for one first when there is none or it has ended. */
    private suspend fun <T> signedIn(work: suspend () -> T): T {
        val isKnown = graph.session.isSignedIn()
        if (!isKnown) {
            signIn()
        }
        return try {
            work()
        } catch (error: SignInNeeded) {
            if (!isKnown) {
                throw error
            }
            signIn()
            work()
        }
    }

    private class SignInFailed(val notice: Notice) : Exception("The sign-in did not work out.")

    private inner class TerminalAround : TerminalHost {
        override suspend fun <T> online(work: suspend () -> T): Attempt<T> = try {
            attempt { signedIn(work) }
        } catch (failed: SignInFailed) {
            Attempt.Failed(failed.notice)
        }

        /* A locked application asks for the finger by itself as soon as it is on the screen. */
        override suspend fun openVault(): Boolean = withTimeoutOrNull(OPENING_MS) {
            requests.filterNotNull().first().inbox.first { it.isLoaded }
        } != null

        override suspend fun cameBack() {
            isVisible.first { !it }
            isVisible.first { it }
            /* An answer that came while the system kept the application frozen is read first. */
            delay(CLOSED_MS)
        }

        override fun afterPage() {
            graph.front.browserDone()
            graph.front.returnToFront()
        }
    }

    private suspend fun signIn() {
        current.update { if (it is AppState.Connect) AppState.Connect(ConnectStep.SigningIn) else it }
        val outcome = try {
            graph.session.signIn { url ->
                if (!withContext(Dispatchers.Main) { graph.front.openBrowser(url) }) {
                    throw SignInFailed(Notice.NoBrowser)
                }
            }
        } finally {
            graph.front.browserDone()
        }
        graph.front.returnToFront()
        when (outcome) {
            SignInOutcome.SignedIn -> Unit
            SignInOutcome.Refused -> throw SignInFailed(Notice.SignInRefused)
            SignInOutcome.TimedOut -> throw SignInFailed(Notice.SignInTimedOut)
        }
    }

    /* Unlocking and locking */

    fun unlock(): Unit = ask {
        if (!graph.front.hasScreenLock()) {
            current.value = AppState.Locked(notice = Notice.NoScreenLock)
            return@ask
        }
        current.value = AppState.Locked(isBusy = true)
        val isCalled = called.value != Call.None
        val session = attempt {
            if (graph.front.askOwner(isDeliberate = isCalled)) {
                if (isCalled) pass.give()
                openKept()
            } else {
                null
            }
        }
        when (session) {
            is Attempt.Failed -> current.value = AppState.Locked(notice = session.notice)
            is Attempt.Done -> if (session.value == null) current.value = AppState.Locked(notice = Notice.OwnerRefused) else sync().also { attend() }
        }
    }

    /** Shows the kept copy at once; the network comes after. */
    private suspend fun openKept(): OpenSession? = withContext(Dispatchers.Default) {
        val device = graph.files.device() ?: throw DeviceKeyLost()
        val kept = graph.files.answer()
        val answer = kept?.vault ?: graph.transport.load() ?: throw DeviceKeyLost()
        val vaultKey = unlockWith(device, answer) ?: throw DeviceKeyLost()
        val vault = openRemoteVault(vaultKey, answer, device.vaultId, device.seen)
        val entries = (vault as? OpenedVault.Ok)?.entries.orEmpty()
        OpenSession(device, vaultKey, graph).also {
            opened = it
            current.value = AppState.Open(entries, answer.devicesBeside(device), Sync.Working, kept?.at ?: System.currentTimeMillis())
        }
    }

    fun lock() {
        attending?.cancel()
        if (isAtRequests && requests.value?.inbox?.value?.waiting?.isNotEmpty() == true) called.value = Call.Looking
        requests.value = null
        opened?.vaultKey?.wipe()
        opened = null
        pass.drop()
        current.update { if (it is AppState.Open) AppState.Locked() else it }
    }

    fun hidden() {
        isVisible.value = false
        pass.drop()
        clock.hidden()
        locking?.cancel()
        locking = viewModelScope.launch {
            delay(clock.leftMs(limitMs()) ?: 0)
            isLettingIn.first { !it }
            lock()
        }
    }

    /** Called before anything is drawn: a frozen application did not count the time. */
    fun shown() {
        locking?.cancel()
        if (clock.isDue(limitMs())) {
            lock()
        }
        clock.shown()
        isVisible.value = true
    }

    private fun limitMs(): Long = graph.settings.lockAfterSeconds.value * 1000L

    override fun onCleared(): Unit = lock()

    /* The open vault */

    fun refresh() {
        viewModelScope.launch { sync() }
    }

    fun signInAgain(): Unit = ask {
        when (val outcome = attemptSignIn()) {
            null -> sync()
            else -> becomeStale(outcome)
        }
    }

    private suspend fun attemptSignIn(): Notice? = try {
        (attempt { signIn() } as? Attempt.Failed)?.notice
    } catch (failed: SignInFailed) {
        failed.notice
    }

    private suspend fun sync(): Unit = conversation.withLock {
        val session = opened ?: return
        current.update { if (it is AppState.Open) it.copy(sync = Sync.Working) else it }
        val answer = attempt { withContext(Dispatchers.Default) { session.client.open() } }
        if (session !== opened) {
            return
        }
        when (answer) {
            is Attempt.Failed -> becomeStale(answer.notice)
            is Attempt.Done -> when (val vault = answer.value) {
                is OpenedVault.Refused -> becomeStale(noticeOf(vault.why))
                is OpenedVault.Ok -> if (vault.remote.hasKeyOf(session.device)) becomeLive(session, vault) else forgetPhone(Notice.Removed)
            }
        }
    }

    private fun becomeStale(why: Notice): Unit = current.update { if (it is AppState.Open) it.copy(sync = Sync.Stale(why)) else it }

    private fun becomeLive(session: OpenSession, vault: OpenedVault.Ok): Unit = current.update {
        if (it is AppState.Open) AppState.Open(vault.entries, vault.remote.devicesBeside(session.device), Sync.Live, System.currentTimeMillis()) else it
    }

    /** `null` when the change is saved. Goes on when the screen that asked for it is gone. */
    suspend fun change(plan: (List<OpenedEntry>) -> Plan): Notice? = viewModelScope.async { save(plan) }.await()

    private suspend fun save(plan: (List<OpenedEntry>) -> Plan): Notice? {
        val session = opened ?: return Notice.NotSaved
        return when (val outcome = attempt { update(session, plan) }) {
            is Attempt.Failed -> outcome.notice
            is Attempt.Done -> noticeOf(outcome.value)
        }
    }

    private suspend fun update(session: OpenSession, plan: (List<OpenedEntry>) -> Plan): UpdateOutcome = conversation.withLock {
        withContext(Dispatchers.Default) { session.client.update(plan) }.also {
            if (it is UpdateOutcome.Saved && session === opened) becomeLive(session, it.vault)
        }
    }

    /* The requests of computers */

    /** Looks for requests while the vault is open and on the screen; a notification makes it look at once. */
    private fun attend() {
        val session = opened ?: return
        val desk = RequestDesk(graph, session, viewModelScope, ::confirm, ::letIn, ::showPage) { update(session, it) }
        requests.value = desk
        attending?.cancel()
        attending = viewModelScope.launch {
            launch { graph.notifications.turnOn() }
            launch { graph.updates.look() }
            while (true) {
                isVisible.first { it }
                val isCalled = called.value == Call.Looking
                val hasNews = desk.load()
                if (isCalled) called.compareAndSet(Call.Looking, Call.Ready)
                /* What is asked for may be an entry that another device has added since. */
                if (hasNews) sync()
                withTimeoutOrNull(ASKS_POLL_MS) { merge(graph.arrivals, called.filter { it == Call.Looking }).first() }
            }
        }
    }

    /** One finger, not two, for the first answer after an unlock on the way to it. */
    private suspend fun confirm(what: Confirming, about: String): Boolean =
        pass.spend(what) || graph.front.askOwner(what, about)

    /** The page is above the application, which is then hidden; when it is shown again without an answer, the owner has closed the page. */
    private suspend fun letIn(action: Action.SignIn, computer: String): AgentCode {
        isLettingIn.value = true
        return graph.agentSignIn.codeFor(
            with(action) { AgentWish(codeChallenge, services, permissions, hours, request, machine?.let { NewComputer(it, shown(computer)) }) },
            openBrowser = { url -> withContext(Dispatchers.Main) { graph.front.openBrowser(url) } },
            isClosed = {
                isVisible.first { !it }
                isVisible.first { it }
                /* An answer that came while the system kept the application frozen is read first. */
                delay(CLOSED_MS)
            },
        )
    }

    /**
     * Nothing of this application waits behind the page, so a vault that is due to lock meanwhile locks. The provider remembers what
     * was made there, and the request says so when it is opened again.
     */
    private suspend fun showPage(url: String): Boolean {
        val isOpened = withContext(Dispatchers.Main) { graph.front.openPage(url) }
        if (isOpened) {
            isVisible.first { !it }
            isVisible.first { it }
        }
        return isOpened
    }

    /** After the answer is sent, not before: a vault that is due to lock locks as soon as this is over. */
    private fun backFromLettingIn() {
        if (isLettingIn.value) {
            isLettingIn.value = false
            graph.front.browserDone()
            graph.front.returnToFront()
        }
    }

    /**
     * `null` when it is done. The question goes away with the screen that asks; what was confirmed goes on without it.
     * [isSeen]: the whole request was on the screen, and nothing over it. Only then may the unlock stand for the finger.
     */
    suspend fun answer(isSeen: Boolean = false, work: suspend Approver.() -> AnswerOutcome): Notice? {
        if (graph.front.cover == Cover.Pressed) return Notice.Covered
        if (!isSeen || graph.front.cover != Cover.None) pass.drop()
        val desk = requests.value ?: return Notice.NotYet
        val answered = try {
            desk.act(work)
        } finally {
            backFromLettingIn()
        }
        return answered.also { notice ->
            pass.drop()
            viewModelScope.launch {
                if (notice == Notice.Changed || notice == Notice.Gone) sync()
                desk.load()
            }
        }
    }

    /** The same for a device that holds the vault key: the list of devices is loaded again after it. */
    suspend fun removeDevice(device: StoredKey): Notice? = answer { removeKey(device.keyId, device.label) }.also { viewModelScope.launch { sync() } }

    fun callToRequests() {
        called.value = Call.Looking
    }

    fun requestsSeen() {
        called.value = Call.None
        graph.notice.clear()
    }

    /** A vault that locks here opens here again. */
    fun atRequests(isThere: Boolean) {
        isAtRequests = isThere
    }

    /* Leaving */

    fun disconnect(): Unit = ask {
        lock()
        current.value = AppState.Starting
        forgetPhone(null)
    }

    private suspend fun forgetPhone(why: Notice?) {
        graph.notifications.turnOff()
        graph.notice.clear()
        graph.files.device()?.let { DeviceKeystore.forget(it.keyId) }
        graph.terminals.get().computers.forEach { TerminalKeystore.forget(it.clientId) }
        TerminalSigner.forget()
        graph.files.forgetVault()
        graph.session.forget()
        lock()
        current.value = AppState.Connect(notice = why)
    }

    /** A new question to the owner replaces the one before. */
    private fun ask(work: suspend () -> Unit) {
        asking?.cancel()
        asking = viewModelScope.launch {
            try {
                work()
            } catch (failed: SignInFailed) {
                current.value = AppState.Connect(notice = failed.notice)
            }
        }
    }
}
