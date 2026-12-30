package com.undeadliner.secret.ui.requests

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.undeadliner.secret.R
import com.undeadliner.secret.app.Attempt
import com.undeadliner.secret.approval.Action
import com.undeadliner.secret.approval.Choice
import com.undeadliner.secret.approval.LinkWish
import com.undeadliner.secret.approval.ReadItem
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.approval.changesOf
import com.undeadliner.secret.approval.exactMatch
import com.undeadliner.secret.approval.firstChoices
import com.undeadliner.secret.approval.hostOf
import com.undeadliner.secret.approval.itemsOf
import com.undeadliner.secret.approval.proposed
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.approval.similarTo
import com.undeadliner.secret.crypto.randomBytes
import com.undeadliner.secret.crypto.toBase64url
import com.undeadliner.secret.ui.Page
import com.undeadliner.secret.ui.ScrollingColumn
import com.undeadliner.secret.vault.OpenedEntry
import com.undeadliner.secret.vault.VaultEntry

private const val ENTRY_ID_BYTES = 12

/** Asks the provider whose link it is; `null` when the vault has just locked. */
typealias LookForLink = suspend (request: String) -> Attempt<LinkWish?>?

/** One request. It stays the one that was opened: what the server shows later cannot take its place under the finger. */
@Composable
fun RequestScreen(waiting: Waiting, entries: List<OpenedEntry>, onAnswer: AnswerWork, onLook: LookForLink, onTerminal: (Waiting.Question) -> Unit, onBack: () -> Unit) {
    val decision = rememberDecision(onAnswer)
    /* While the answer is on its way, and after it, the page goes on showing what the owner has decided about. */
    val decided = remember { mutableStateOf(entries) }
    if (decision.isOpen) decided.value = entries
    val asking = Asking(waiting, decided.value, decision, rememberEntrance(), onBack)
    when (waiting) {
        is Waiting.NewComputer -> Unit
        is Waiting.Unreadable -> RequestPage(asking, null) { UnfitText(stringResource(R.string.request_unreadable_text), it) }
        is Waiting.Question -> when (val action = waiting.ask.action) {
            is Action.Read -> ReadRequest(asking, waiting, action.names)
            Action.ListNames -> ListRequest(asking, waiting)
            is Action.Save -> SaveRequest(asking, waiting, action.entry)
            is Action.SignIn -> SignInRequest(asking, waiting, action)
            is Action.MemberLink -> LinkRequest(asking, waiting, action.request, onLook)
            is Action.Terminal -> {
                val yes = Yes(stringResource(R.string.terminal_connect), icon = R.drawable.ic_sign_in) { onTerminal(waiting) }
                RequestPage(asking, yes) { Box(it) { TellingRow(R.drawable.ic_fingerprint, stringResource(R.string.terminal_then)) } }
            }
            Action.Unknown -> RequestPage(asking, null) { UnfitText(stringResource(R.string.request_unknown_action), it) }
            is Action.SignInUnfit -> RequestPage(asking, null) { UnfitText(stringResource(R.string.request_unknown_permission, action.unknown.joinToString()), it) }
            is Action.SaveUnfit -> RequestPage(asking, null) {
                UnfitText(if (action.fields.isEmpty()) stringResource(R.string.request_unfit) else stringResource(R.string.request_unknown, action.fields.joinToString { name -> shown(name) }), it)
            }
        }
    }
}

/** What stays the same on the page of every request. */
private class Asking(val waiting: Waiting, val entries: List<OpenedEntry>, val decision: Decision, val entrance: Entrance, val onBack: () -> Unit)

/** The computer, what it asks for in one sentence, its own words, and then [content]: what the application knows about it. */
@Composable
private fun RequestPage(asking: Asking, yes: Yes?, scroll: ScrollState = rememberScrollState(), content: @Composable (Modifier) -> Unit) {
    val waiting = asking.waiting
    val question = waiting as? Waiting.Question
    val entrance = asking.entrance
    SeeToTheEnd(asking.decision, scroll)
    val refuse = { asking.decision.refuse({ refuse(waiting) }, asking.onBack) }
    Page(
        title = stringResource(R.string.requests_one),
        onBack = asking.onBack,
        bottom = { AnswerBar(asking.decision, yes, refuse) },
    ) { inner ->
        ScrollingColumn(inner, scroll) {
            PageHero(entrance, badgeOf(waiting, asking.entries), asking.decision.stage, isAlarming = isUnfit(waiting))
            Box(Modifier.entering(entrance, 1)) {
                HeroWords(
                    headline = headlineOf(waiting, asking.entries),
                    warning = stringResource(R.string.computer_not_here).takeIf { question?.isConfirmedHere == false },
                    quiet = { QuietLine(question?.ask?.program?.let(::shown)?.ifEmpty { null }, waiting.since) },
                )
            }
            question?.let { ReasonBubble(shown(it.label), shown(it.ask.reason), Modifier.entering(entrance, 2)) }
            content(Modifier.entering(entrance, 3))
        }
    }
}

@Composable
private fun UnfitText(text: String, modifier: Modifier): Unit = Docked(listOf { WarningPart(text, it) }, modifier)

@Composable
private fun ListRequest(asking: Asking, question: Waiting.Question) {
    val count = asking.entries.size
    val label = stringResource(R.string.allow)
    val yes = Yes(label, "$label. ${stringResource(R.string.confirm_grant_names)}") { asking.decision.grant({ giveNames(question) }, asking.onBack) }
    RequestPage(asking, yes) { modifier ->
        Column(modifier) {
            TellingRow(R.drawable.ic_visible, pluralStringResource(R.plurals.wants_entries, count, count), stringResource(R.string.names_seen))
            TellingRow(R.drawable.ic_hidden, stringResource(R.string.names_no_values))
        }
    }
}

@Composable
private fun SignInRequest(asking: Asking, question: Waiting.Question, action: Action.SignIn) {
    var chosen by remember { mutableStateOf(action) }
    val given = chosen.permissions.map { permissionText(it) } + chosen.services.map(::hostOf)
    val label = if (given.isEmpty()) stringResource(R.string.request_nothing_chosen) else stringResource(R.string.go_to_sign_in, hoursText(chosen.hours))
    val spoken = if (given.isEmpty()) label else "$label. ${stringResource(R.string.answered_signed_in, given.joinToString())}"
    val yes = Yes(label, spoken, given.isNotEmpty(), icon = R.drawable.ic_sign_in) { asking.decision.grant({ signIn(question, chosen) }, asking.onBack) }
    RequestPage(asking, yes) { SignInParts(action, SignInChoice(chosen, asking.decision.isOpen) { next -> chosen = next }, it) }
}

/** The names are the provider's; before they are here nothing can be allowed. They are asked for again after every try. */
@Composable
private fun LinkRequest(asking: Asking, question: Waiting.Question, request: String, onLook: LookForLink) {
    var look by remember { mutableStateOf<LinkLook>(LinkLook.Loading) }
    var tries by remember { mutableIntStateOf(0) }
    val decision = asking.decision
    LaunchedEffect(tries, decision.isBusy) { if (decision.isOpen) look = lookOf(onLook(request)) }
    val wish = (look as? LinkLook.Known)?.wish
    val label = stringResource(if (wish?.isMade == true) R.string.link_close else R.string.link_allow)
    val spoken = wish?.let { "$label. ${shown(it.member)}, ${shown(it.app)}" } ?: label
    val isPossible = wish != null && (wish.canMake || wish.isMade)
    val make = { seen: LinkWish, isAnother: Boolean -> decision.grant({ memberLink(question, request, seen, isAnother) }, asking.onBack) }
    val icon = if (wish?.isMade == true) R.drawable.ic_check else R.drawable.ic_sign_in
    val yes = Yes(label, spoken, isPossible, icon = icon, done = R.string.answered_link_done) { wish?.let { make(it, false) } }
    val another = wish?.takeIf { it.isMade && it.canMake && decision.isOpen }?.let { seen -> { make(seen, true) } }
    RequestPage(asking, yes.takeUnless { look == LinkLook.Gone }) { LinkParts(look, { look = LinkLook.Loading; tries += 1 }, another, it) }
}

private fun lookOf(answer: Attempt<LinkWish?>?): LinkLook = when (answer) {
    is Attempt.Done -> answer.value?.let(LinkLook::Known) ?: LinkLook.Gone
    is Attempt.Failed, null -> LinkLook.Failed
}

@Composable
private fun ReadRequest(asking: Asking, question: Waiting.Question, names: List<String>) {
    val entries = asking.entries
    val decision = asking.decision
    /* What the owner has decided; the rest follows the entries, which may still be loading. */
    val picked = remember { mutableStateMapOf<Int, String>() }
    val declined = remember { mutableStateMapOf<Int, Boolean>() }
    var choosing by remember { mutableStateOf<Int?>(null) }
    val scroll = rememberScrollState()
    val candidates = firstChoices(names, entries).mapIndexed { at, first -> picked[at]?.let(Choice::Give) ?: first }
    val choices = candidates.mapIndexed { at, candidate -> if (at in declined) Choice.Refuse else candidate }
    choosing?.let { at ->
        val pick = { entryId: String -> picked[at] = entryId; declined.remove(at); choosing = null }
        PickEntry(names[at], entries, onPick = pick, onBack = { choosing = null })
        return
    }
    val given = itemsOf(names, choices, entries).filterIsInstance<ReadItem.Given>().map { shown(it.entry.name) }
    RequestPage(asking, givingYes(given, names.size) { decision.grant({ giveEntries(question, names, choices, entries) }, asking.onBack) }, scroll) { _ ->
        Column(verticalArrangement = Arrangement.spacedBy(DOCK_GAP)) {
            itemsOf(names, candidates, entries).forEachIndexed { at, item ->
                val shape = dockedShape(at, names.size)
                val choose = { choosing = at }
                Box(Modifier.entering(asking.entrance, 3 + at)) {
                    if (item is ReadItem.Given) {
                        GiveRow(
                            asked = item.asked,
                            entry = item.entry,
                            isGiven = at !in declined,
                            isEnabled = decision.isOpen,
                            shape = shape,
                            onGive = { isGiven -> if (isGiven) declined.remove(at) else declined[at] = true },
                            onChoose = choose.takeIf { exactMatch(item.asked, entries) == null },
                        )
                    } else {
                        ChooseRow(item.asked, decision.isOpen, shape, choose)
                    }
                }
            }
        }
    }
}

/** The number on the button; the names for TalkBack, because the rows may be off the screen. */
@Composable
private fun givingYes(given: List<String>, asked: Int, onPress: () -> Unit): Yes {
    val label = when (given.size) {
        0 -> stringResource(R.string.request_nothing_chosen)
        asked -> stringResource(R.string.allow_all, asked)
        else -> stringResource(R.string.allow_some, given.size, asked)
    }
    val spoken = if (given.isEmpty()) label else "$label. ${stringResource(R.string.request_will_give, given.joinToString())}"
    return Yes(label, spoken, given.isNotEmpty(), onPress = onPress)
}

@Composable
private fun SaveRequest(asking: Asking, question: Waiting.Question, asked: VaultEntry) {
    val current = exactMatch(asked.name, asking.entries)
    val newId = remember { toBase64url(randomBytes(ENTRY_ID_BYTES)) }
    val wanted = proposed(asked, current?.entry)
    val look = SaveLook(
        wanted = wanted,
        current = current?.entry,
        changes = changesOf(current?.entry, wanted),
        similar = if (current == null) similarTo(asked.name, asking.entries) else emptyList(),
    )
    val label = stringResource(if (look.isReplacing) R.string.allow_replace else R.string.allow_save)
    val spoken = if (look.isReplacing) stringResource(R.string.request_will_replace, shown(asked.name)) else stringResource(R.string.wants_save, shown(asked.name))
    val yes = Yes(label, "$label. $spoken", done = R.string.answer_saved) {
        asking.decision.grant({ save(question, current?.entryId ?: newId, current?.entry, wanted) }, asking.onBack)
    }
    RequestPage(asking, yes) { SaveCard(look, it) }
}
