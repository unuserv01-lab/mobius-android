package com.mobius.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mobius.MobiusApp
import com.mobius.R
import com.mobius.ai.GoogleAuth
import com.mobius.bubble.BubbleService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

/** v8 — drawer destinations (replaces the v7 bottom nav). */
enum class MobiusDestination {
    HOME,
    CHAT_HISTORY,
    LOG,
    SETTINGS,
    SKILLS,
}

// ------------------------------------------------------------------ drawer icons
//
// Same no-new-dependency pattern as MainActivity.kt: canonical Material path
// data drawn with ImageVector.Builder. Helper copied from MainActivity.kt
// (renamed — MainActivity's mobiusIcon is file-private).

private const val EDIT_PATH_DATA =
    "M3 17.25V21h3.75L17.81 9.94l-3.75-3.75L3 17.25zM20.71 7.04c.39-.39.39-1.02 0-1.41l-2.34-2.34c-.39-.39-1.02-.39-1.41 0l-1.83 1.83 3.75 3.75 1.83-1.83z"
private const val LIST_PATH_DATA =
    "M3 13h2v-2H3v2zm0 4h2v-2H3v2zm0-8h2V7H3v2zm4 4h14v-2H7v2zm0 4h14v-2H7v2zM7 7v2h14V7H7z"
private const val CLOSE_PATH_DATA =
    "M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z"
private const val CHEVRON_DOWN_PATH_DATA =
    "M7.41 8.59L12 13.17l4.59-4.58L18 10l-6 6-6-6 1.41-1.41z"

// v9.0 — canonical Material "extension" (puzzle piece) for the Skills row.
private const val PUZZLE_PATH_DATA =
    "M20.5 11H19V7c0-1.1-.9-2-2-2h-4V3.5C13 2.12 11.88 1 10.5 1S8 2.12 8 3.5V5H4c-1.1 0-1.99.9-1.99 2v3.8H3.5c1.49 0 2.7 1.21 2.7 2.7s-1.21 2.7-2.7 2.7H2V20c0 1.1.9 2 2 2h3.8v-1.5c0-1.49 1.21-2.7 2.7-2.7 1.49 0 2.7 1.21 2.7 2.7V22H17c1.1 0 2-.9 2-2v-4h1.5c1.38 0 2.5-1.12 2.5-2.5S21.88 11 20.5 11z"

// v9.0 — canonical Material "brightness" icons for the theme row.
private const val DARK_MODE_PATH_DATA =
    "M12 3c-4.97 0-9 4.03-9 9s4.03 9 9 9 9-4.03 9-9c0-.46-.04-.92-.1-1.36-.98 1.37-2.58 2.26-4.4 2.26-3.03 0-5.5-2.47-5.5-5.5 0-1.82.89-3.42 2.26-4.4-.44-.06-.9-.1-1.36-.1z"
private const val LIGHT_MODE_PATH_DATA =
    "M12 7c-2.76 0-5 2.24-5 5s2.24 5 5 5 5-2.24 5-5-2.24-5-5-5zM2 13h2c.55 0 1-.45 1-1s-.45-1-1-1H2c-.55 0-1 .45-1 1s.45 1 1 1zm18 0h2c.55 0 1-.45 1-1s-.45-1-1-1h-2c-.55 0-1 .45-1 1s.45 1 1 1zM11 2v2c0 .55.45 1 1 1s1-.45 1-1V2c0-.55-.45-1-1-1s-1 .45-1 1zm0 18v2c0 .55.45 1 1 1s1-.45 1-1v-2c0-.55-.45-1-1-1s-1 .45-1 1zM5.99 4.58c-.39-.39-1.03-.39-1.41 0-.39.39-.39 1.03 0 1.41l1.06 1.06c.39.39 1.03.39 1.41 0s.39-1.03 0-1.41L5.99 4.58zm12.37 12.37c-.39-.39-1.03-.39-1.41 0-.39.39-.39 1.03 0 1.41l1.06 1.06c.39.39 1.03.39 1.41 0 .39-.39.39-1.03 0-1.41l-1.06-1.06zm1.06-10.96c.39-.39.39-1.03 0-1.41-.39-.39-1.03-.39-1.41 0l-1.06 1.06c-.39.39-.39 1.03 0 1.41s1.03.39 1.41 0l1.06-1.06zM7.05 18.36c.39-.39.39-1.03 0-1.41-.39-.39-1.03-.39-1.41 0l-1.06 1.06c-.39.39-.39 1.03 0 1.41s1.03.39 1.41 0l1.06-1.06z"

private fun drawerIcon(name: String, vararg pathData: String): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        pathData.forEach { path ->
            addPath(
                pathData = PathParser().parsePathString(path).toNodes(),
                fill = SolidColor(Color.Black),
            )
        }
    }.build()

private val MobiusEditIcon: ImageVector by lazy { drawerIcon("Edit", EDIT_PATH_DATA) }
private val MobiusListIcon: ImageVector by lazy { drawerIcon("List", LIST_PATH_DATA) }
private val MobiusCloseIcon: ImageVector by lazy { drawerIcon("Close", CLOSE_PATH_DATA) }
private val MobiusChevronDownIcon: ImageVector by lazy { drawerIcon("ChevronDown", CHEVRON_DOWN_PATH_DATA) }
private val MobiusPuzzleIcon: ImageVector by lazy { drawerIcon("Puzzle", PUZZLE_PATH_DATA) }
private val MobiusDarkIcon: ImageVector by lazy { drawerIcon("DarkMode", DARK_MODE_PATH_DATA) }
private val MobiusLightIcon: ImageVector by lazy { drawerIcon("LightMode", LIGHT_MODE_PATH_DATA) }

private val drawerEntryDateFormat = SimpleDateFormat("d MMM, HH:mm", Locale.getDefault())

/**
 * v8 — navigation drawer (Gemini-style layout, MOBIUS content only).
 *
 * Only real destinations: new chat, chat history, log, settings, plus the
 * floating-bubble toggle and the Google account row. No fake items.
 * Rendered inside [ModalNavigationDrawer] by MainTabs; [onNavigate] only
 * changes the destination (MainTabs closes the drawer), [onCloseDrawer]
 * just closes it.
 *
 * v8.9 — hitam pekat (background #050505, tanpa tint ungu); jarak antar
 * item dirapatkan; Riwayat PINDAH ke bawah baris Bubble mengambang dan
 * menjadi baris expand/collapse: diklik → daftar sesi muncul inline di
 * bawahnya; ketuk satu entri → sesi itu dibuka (Home menampilkan
 * percakapannya). Ikon tiap item tetap seperti aslinya (Log = ikon daftar,
 * Riwayat = ikon jam).
 */
@Composable
fun MobiusDrawer(
    app: MobiusApp,
    currentDestination: MobiusDestination,
    onNavigate: (MobiusDestination) -> Unit,
    onCloseDrawer: () -> Unit,
) {
    val strings = LocalStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bubbleOn by app.permissions.bubbleEnabled.collectAsState(initial = false)
    val perms by rememberPermissionStatus(app.permissions)
    // Synchronous reads (same as GoogleAccountSettings): cached tokens after
    // the first load, so this is cheap on recomposition.
    val signedIn = GoogleAuth.isSignedIn()
    val email = GoogleAuth.accountEmail()
    // v8.9 — sesi riwayat untuk daftar inline (terbaru dulu); expand state
    // hanya hidup selama drawer terbuka (remember, bukan DataStore).
    val summaries by app.memoryStore.observeSessionSummaries().collectAsState(initial = emptyList())
    var historyExpanded by remember { mutableStateOf(false) }
    // v9.0 — tema aktif (DataStore, sama seperti bahasa); baris Tema di
    // drawer menulisnya langsung, tanpa masuk Settings.
    val themeManager = remember { ThemeManager(context) }
    val theme by themeManager.theme.collectAsState(initial = AppTheme.DARK)
    // Urutan tampil = sumber tunggal dari drawerRows() (diuji DrawerModelTest).
    val rows = drawerRows(historyExpanded, summaries.map { it.session.id })
    val summariesById = remember(summaries) { summaries.associateBy { it.session.id } }

    ModalDrawerSheet(drawerContainerColor = MobiusBackground) {
        Column(
            Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Header: logo + gradient MOBIUS + close button.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MobiusGradientBrush),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_launcher_foreground),
                        contentDescription = "MOBIUS",
                        modifier = Modifier.size(36.dp).clip(CircleShape),
                    )
                }
                Text(
                    "MOBIUS",
                    style = MaterialTheme.typography.titleLarge.copy(
                        brush = MobiusGradientBrush,
                        fontWeight = FontWeight.Bold,
                    ),
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onCloseDrawer) {
                    Icon(
                        imageVector = MobiusCloseIcon,
                        contentDescription = strings.panel.panelClose,
                    )
                }
            }

            rows.forEach { row ->
                when (row.kind) {
                    DrawerRowKind.NEW_CHAT -> NavigationDrawerItem(
                        label = { Text(strings.drawer.drawerNewChat) },
                        icon = { Icon(imageVector = MobiusEditIcon, contentDescription = null) },
                        selected = false,
                        onClick = {
                            scope.launch { app.memoryStore.newChatSession() }
                            onNavigate(MobiusDestination.HOME)
                            onCloseDrawer()
                        },
                    )
                    DrawerRowKind.LOG -> NavigationDrawerItem(
                        label = { Text(strings.drawer.drawerLog) },
                        icon = { Icon(imageVector = MobiusListIcon, contentDescription = null) },
                        selected = currentDestination == MobiusDestination.LOG,
                        onClick = {
                            onNavigate(MobiusDestination.LOG)
                            onCloseDrawer()
                        },
                    )
                    DrawerRowKind.SETTINGS -> NavigationDrawerItem(
                        label = { Text(strings.tabs.tabSettings) },
                        icon = { Icon(imageVector = MobiusSettingsIcon, contentDescription = null) },
                        selected = currentDestination == MobiusDestination.SETTINGS,
                        onClick = {
                            onNavigate(MobiusDestination.SETTINGS)
                            onCloseDrawer()
                        },
                    )
                    // v9.0 — Skills: daftar skill + Tambah Skill. Letaknya
                    // di antara Pengaturan dan Bubble mengambang.
                    DrawerRowKind.SKILLS -> NavigationDrawerItem(
                        label = { Text(strings.drawer.drawerSkills) },
                        icon = { Icon(imageVector = MobiusPuzzleIcon, contentDescription = null) },
                        selected = currentDestination == MobiusDestination.SKILLS,
                        onClick = {
                            onNavigate(MobiusDestination.SKILLS)
                            onCloseDrawer()
                        },
                    )
                    DrawerRowKind.BUBBLE_TOGGLE -> {
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        // Floating bubble toggle (same calls as the old Home card).
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                strings.home.homeFloatingBubble,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Switch(
                                checked = bubbleOn,
                                onCheckedChange = { on ->
                                    if (on) {
                                        scope.launch { app.permissions.setBubbleEnabled(true) }
                                        BubbleService.start(context)
                                    } else {
                                        BubbleService.stop(context)
                                        scope.launch { app.permissions.setBubbleEnabled(false) }
                                    }
                                },
                            )
                        }
                        if (!perms.overlay) {
                            Text(
                                strings.home.homeBubbleNoOverlay,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    // v9.0 — Tema Gelap/Terang (koreksi Tuan 27 Nov 18:57:
                    // di drawer, tepat di BAWAH Bubble mengambang, di atas
                    // Riwayat — BUKAN di Settings). Dua pilihan eksplisit,
                    // bukan switch buta: yang aktif beraksen ungu.
                    DrawerRowKind.THEME -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        ) {
                            Icon(
                                imageVector = if (theme == AppTheme.DARK) MobiusDarkIcon else MobiusLightIcon,
                                contentDescription = null,
                                modifier = Modifier.padding(end = 12.dp),
                            )
                            Text(
                                strings.v9.theme.themeLabel,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            ThemePill(
                                label = strings.v9.theme.themeDark,
                                selected = theme == AppTheme.DARK,
                                onClick = { scope.launch { themeManager.setTheme(AppTheme.DARK) } },
                            )
                            ThemePill(
                                label = strings.v9.theme.themeLight,
                                selected = theme == AppTheme.LIGHT,
                                onClick = { scope.launch { themeManager.setTheme(AppTheme.LIGHT) } },
                            )
                        }
                    }
                    DrawerRowKind.HISTORY -> NavigationDrawerItem(
                        label = { Text(strings.tabs.tabHistory) },
                        icon = { Icon(imageVector = MobiusHistoryIcon, contentDescription = null) },
                        selected = false,
                        badge = {
                            Icon(
                                imageVector = MobiusChevronDownIcon,
                                contentDescription = null,
                                modifier = Modifier.rotate(if (historyExpanded) 180f else 0f),
                            )
                        },
                        onClick = { historyExpanded = !historyExpanded },
                    )
                    DrawerRowKind.HISTORY_ENTRY -> {
                        val summary = summariesById[row.sessionId]
                        if (summary != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        scope.launch {
                                            app.memoryStore.openSession(summary.session.id)
                                        }
                                        onNavigate(MobiusDestination.HOME)
                                        onCloseDrawer()
                                    }
                                    .padding(start = 16.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        sessionDisplayTitle(strings, summary),
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                    )
                                    Text(
                                        strings.history.histMessageCount.format(summary.messageCount) +
                                            " • " + drawerEntryDateFormat.format(
                                                Date(summary.session.updatedAt)
                                            ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            // v8.9 — jalan ke layar Riwayat lengkap (hapus sesi + detail)
            // tetap ada: tanpa baris ini layar itu tak lagi terjangkau dari
            // drawer manapun. Hanya tampil saat Riwayat dibuka.
            if (historyExpanded) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onNavigate(MobiusDestination.CHAT_HISTORY)
                            onCloseDrawer()
                        }
                        .padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        strings.homeModel.chatHistoryTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            // Account row (bottom): signed in = initial + email -> Settings;
            // not signed in = login prompt -> Google Sign-In.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (signedIn) {
                            onNavigate(MobiusDestination.SETTINGS)
                            onCloseDrawer()
                        } else {
                            runCatching {
                                context.startActivity(GoogleAuth.buildAuthIntent())
                            }
                        }
                    },
            ) {
                if (signedIn && !email.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MobiusGradientBrush),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            email.take(1).uppercase(),
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                    }
                    Text(
                        email,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                } else {
                    Column(Modifier.weight(1f)) {
                        Text(
                            strings.drawer.drawerNotLoggedIn,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            strings.drawer.drawerTapToLogin,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(
                    onClick = {
                        onNavigate(MobiusDestination.SETTINGS)
                        onCloseDrawer()
                    },
                ) {
                    Icon(
                        imageVector = MobiusSettingsIcon,
                        contentDescription = strings.tabs.tabSettings,
                    )
                }
            }
        }
    }
}

/**
 * v9.0 — one half of the drawer theme switch: a small pill button.
 * Selected = filled with the logo accent (primary) + white label;
 * unselected = quiet surface + onSurface label. Both states are
 * theme-aware (no hardcoded colors).
 */
@Composable
private fun ThemePill(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .padding(horizontal = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceContainerHighest
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurface,
        )
    }
}
