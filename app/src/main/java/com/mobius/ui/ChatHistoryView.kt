package com.mobius.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mobius.R
import com.mobius.core.ChatMessage
import kotlinx.coroutines.launch

/**
 * v6 workstream M-UI — ONE shared message list for Home and the bubble.
 *
 * Fed by `app.memoryStore.observeChatMessages()` (oldest first, createdAt
 * ASC); user turns on the right, assistant turns on the left. It shows
 * ONLY what [messages] contains — recording happens at the submit/outcome
 * points in HomeScreen and BubbleService, and is a no-op in MemoryStore
 * when the CHAT_HISTORY flag is OFF, so callers show this view only when
 * the flag is ON. Rows expire only via the memory TTL setting; nothing
 * here ever deletes history early.
 *
 * v7.6 — mockup bubbles (Tuan's order): the two sides must be instantly
 * distinguishable by alignment AND background AND avatar. User = right,
 * logo-gradient bubble, white text, thin white stroke. Agent = left,
 * MOBIUS loop avatar + dark card with a firm glow stroke. The borders
 * stay fully opaque even when the bubble panel behind them is
 * semi-transparent — contrast never drops.
 *
 * v8.0 — WhatsApp-style theme ("Thema WQ"): same data flow and roles,
 * only the look changed. User = right, gradient bubble with a small
 * bottom-right corner + a real triangle tail at the bottom-right.
 * Agent = left, loop avatar + "MOBIUS" label + surfaceVariant card with
 * glow stroke, small bottom-left corner + a real triangle tail at the
 * bottom-left. Bubbles are at most ~80% of the available width, with
 * 8 dp between them and 12 dp of side padding.
 *
 * v8.1 — performance + reading position (audit P2, 26 Nov 2026):
 * - LazyColumn, not Column + verticalScroll: only the messages on
 *   screen are composed. The list is a window over the tail of the
 *   session ([CHAT_PAGE_SIZE] newest first); scrolling to the oldest
 *   loaded message loads the next older page. The data source is
 *   unchanged (the full List from MemoryStore) — windowing happens
 *   here, in memory. If a session ever grows so large that even
 *   holding the full List is a problem, MemoryStore needs a
 *   LIMIT/OFFSET query (see the report); this view needs no change
 *   for that, it already takes a List.
 * - reverseLayout: the newest message is item 0 at the bottom, so
 *   loading an older page (appended at the far end) never shifts
 *   what is on screen. Side effect, deliberate: a short history
 *   sits at the BOTTOM of the panel (WhatsApp-style) instead of
 *   the top.
 * - Auto-scroll ONLY when the user is already at the bottom, or
 *   when the new message is the user's own turn. Reading further
 *   up is never interrupted: a "Pesan baru" chip appears instead,
 *   and tapping it jumps to the newest message.
 */
@Composable
fun ChatHistoryView(
    messages: List<ChatMessage>,
    modifier: Modifier = Modifier,
    // v8 — Home passes Dp.Unspecified so the list stretches to fill the
    // space above the input pill; the bubble panel keeps the 320 dp cap.
    maxHeight: Dp = 320.dp,
    // v9.0 — selection mode (chat ⋮ menu "Pilih semua"): when
    // [selectedIds] is non-null, rows are tappable to toggle selection
    // and selected rows are highlighted. Null = normal mode (no
    // selection UI). The bubble panel never passes these.
    selectedIds: Set<Long>? = null,
    onToggleSelect: ((ChatMessage) -> Unit)? = null,
) {
    val strings = LocalStrings.current
    if (messages.isEmpty()) {
        Text(
            strings.panel.chatEmpty,
            style = MaterialTheme.typography.bodySmall,
            // v8.7 — explicit color: this view is also shown inside the
            // bubble panel, where a bare Text() fell back to black.
            color = MaterialTheme.colorScheme.onSurface,
            modifier = modifier,
        )
        return
    }

    // --- Pagination: an in-memory window over the tail of the session. ---
    // Only the newest N messages are composed; scrolling to the oldest
    // loaded one loads the next older page. `visibleCount` only ever
    // grows while this view is alive — a cleared/new session just makes
    // takeLast clamp it, so no reset logic is needed.
    var visibleCount by remember { mutableIntStateOf(CHAT_PAGE_SIZE) }
    val page = remember(messages, visibleCount) {
        messages.takeLast(minOf(visibleCount, messages.size))
    }
    // Newest first: with reverseLayout, index 0 sits at the bottom.
    val display = remember(page) { page.asReversed() }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var isAtBottom by remember { mutableStateOf(true) }
    var showNewMessagesButton by remember { mutableStateOf(false) }

    // "At the bottom" = the newest message (item 0) fully in view.
    // Scrolling back down hides the "Pesan baru" chip again.
    LaunchedEffect(listState) {
        snapshotFlow {
            listState.firstVisibleItemIndex == 0 &&
                listState.firstVisibleItemScrollOffset == 0
        }.collect { atBottom ->
            isAtBottom = atBottom
            if (atBottom) showNewMessagesButton = false
        }
    }

    // Load the next older page when the oldest loaded message scrolls
    // into view. Keyed on messages.size too, so the check re-runs with
    // the fresh list after a new message arrives. The threshold reads
    // totalItemsCount from layoutInfo (not the captured display list),
    // so it can never go stale while the effect runs. Terminates: the
    // count is capped at messages.size, and once the viewport is full
    // the oldest loaded message is no longer visible.
    LaunchedEffect(listState, messages.size) {
        snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()
            lastVisible != null && lastVisible.index >= info.totalItemsCount - 3
        }.collect { nearOldest ->
            if (nearOldest && visibleCount < messages.size) {
                visibleCount = minOf(visibleCount + CHAT_PAGE_SIZE, messages.size)
            }
        }
    }

    // Auto-scroll ONLY when the user is already at the bottom, or when
    // the new message is the user's own turn (their own send, or the
    // reply to a turn they just triggered). Otherwise the reading
    // position is left alone and the "Pesan baru" chip offers the jump.
    var seenSize by remember { mutableIntStateOf(messages.size) }
    LaunchedEffect(messages.size) {
        val grew = messages.size > seenSize
        seenSize = messages.size
        if (grew) {
            if (isAtBottom || messages.lastOrNull()?.role == "user") {
                listState.scrollToItem(0)
                showNewMessagesButton = false
            } else {
                showNewMessagesButton = true
            }
        }
    }

    // BoxWithConstraints so the ~80% cap follows the real width in BOTH
    // callers (Home's full-width list and the narrower bubble panel).
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val maxBubbleWidth = maxWidth * 0.8f
        Box(modifier = Modifier.fillMaxWidth()) {
            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxHeight)
                    // Bottom 8 dp leaves room for the last bubble's tail, which
                    // pokes 7 dp below its bubble (see BubbleTail).
                    .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(display, key = { it.id }) { msg ->
                    ChatMessageRow(
                        msg = msg,
                        maxBubbleWidth = maxBubbleWidth,
                        selected = selectedIds?.contains(msg.id) == true,
                        onToggleSelect = onToggleSelect,
                    )
                }
            }
            if (showNewMessagesButton) {
                FilledTonalButton(
                    onClick = {
                        scope.launch {
                            listState.scrollToItem(0)
                            showNewMessagesButton = false
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp),
                ) {
                    Text(strings.chatNav.chatNewMessages)
                }
            }
        }
    }
}

/** Messages composed at once per page; older pages load on scroll-up. */
private const val CHAT_PAGE_SIZE = 50

/** One bubble: user on the right (gradient), agent on the left (avatar + card). */
@Composable
private fun ChatMessageRow(
    msg: ChatMessage,
    maxBubbleWidth: Dp,
    selected: Boolean = false,
    onToggleSelect: ((ChatMessage) -> Unit)? = null,
) {
    val strings = LocalStrings.current
    // v9.0 — selection mode: the whole row toggles on tap and a selected
    // row gets a soft accent wash. In normal mode the modifier is plain.
    val rowModifier = Modifier.fillMaxWidth()
        .then(if (onToggleSelect != null) Modifier.clickable { onToggleSelect(msg) } else Modifier)
        .then(
            if (selected) Modifier
                .background(
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    RoundedCornerShape(8.dp),
                )
                .padding(4.dp)
            else Modifier
        )
    if (msg.role == "user") {
        // User: right-aligned, gradient bubble, white text.
        Row(
            modifier = rowModifier,
            horizontalArrangement = Arrangement.End,
        ) {
            Box {
                Box(
                    modifier = Modifier
                        .widthIn(max = maxBubbleWidth)
                        .background(
                            brush = MobiusGradientBrush,
                            shape = UserBubbleShape,
                        )
                        .border(
                            width = 1.dp,
                            color = Color.White.copy(alpha = 0.35f),
                            shape = UserBubbleShape,
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Column {
                        Text(
                            strings.panel.chatYou,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.85f),
                        )
                        // v8.9 — teks pesan bisa diseleksi/di-copy.
                        SelectionContainer {
                            Text(
                                msg.text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White,
                            )
                        }
                    }
                }
                // Tail: gradient ends in primary at the
                // bottom-right, so a solid tail in that color
                // blends into the bubble. (v9.0: from the theme,
                // not hardcoded — same purple in both schemes.)
                BubbleTail(
                    fill = MaterialTheme.colorScheme.primary,
                    stroke = Color.White.copy(alpha = 0.35f),
                    agentSide = false,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(y = 7.dp),
                )
            }
        }
    } else {
        // Agent: left-aligned, loop avatar + dark card, firm glow stroke.
        Row(
            modifier = rowModifier,
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(MobiusGradientBrush),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_launcher_foreground),
                    contentDescription = "MOBIUS",
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape),
                )
            }
            Spacer(Modifier.width(8.dp))
            Box {
                Surface(
                    shape = AgentBubbleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        MobiusGlow.copy(alpha = 0.7f),
                    ),
                    modifier = Modifier.widthIn(max = maxBubbleWidth),
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(
                            "MOBIUS",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                        // v8.9 — teks pesan bisa diseleksi/di-copy.
                        SelectionContainer {
                            Text(
                                msg.text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
                BubbleTail(
                    fill = MaterialTheme.colorScheme.surfaceVariant,
                    stroke = MobiusGlow.copy(alpha = 0.7f),
                    agentSide = true,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .offset(y = 7.dp),
                )
            }
        }
    }
}

/** User bubble: every corner round except the small bottom-right (tail side). */
private val UserBubbleShape = RoundedCornerShape(
    topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 4.dp,
)

/** Agent bubble: every corner round except the small bottom-left (tail side). */
private val AgentBubbleShape = RoundedCornerShape(
    topStart = 16.dp, topEnd = 16.dp, bottomStart = 4.dp, bottomEnd = 16.dp,
)

/**
 * v8.0 — WhatsApp-style tail: a real small triangle drawn under the
 * bubble's bottom corner (user: bottom-right, agent: bottom-left). It
 * overlaps the bubble by 1 dp so there is no seam, and its two visible
 * edges carry the same 1 dp stroke as the bubble itself. The tail is
 * positioned with an offset, so it does not change the bubble's measured
 * size — it draws into the 8 dp gap below the bubble.
 */
@Composable
private fun BubbleTail(
    fill: Color,
    stroke: Color,
    agentSide: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(12.dp, 8.dp)) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            if (agentSide) {
                // Left tail: right angle at the top-right, point at bottom-left.
                moveTo(0f, 0f)
                lineTo(w, 0f)
                lineTo(0f, h)
            } else {
                // Right tail: right angle at the top-left, point at bottom-right.
                moveTo(0f, 0f)
                lineTo(w, 0f)
                lineTo(w, h)
            }
            close()
        }
        drawPath(path, fill)
        // Stroke only the two visible edges (hypotenuse + outer vertical
        // edge); the top edge sits inside the bubble.
        val strokeWidth = 1.dp.toPx()
        if (agentSide) {
            drawLine(stroke, Offset(w, 0f), Offset(0f, h), strokeWidth)
            drawLine(stroke, Offset(0f, 0f), Offset(0f, h), strokeWidth)
        } else {
            drawLine(stroke, Offset(0f, 0f), Offset(w, h), strokeWidth)
            drawLine(stroke, Offset(w, 0f), Offset(w, h), strokeWidth)
        }
    }
}
