package app.nazowser.ui

import android.app.Activity
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.nazowser.App
import app.nazowser.core.count
import app.nazowser.core.tr
import app.nazowser.download.Download
import java.util.Locale

fun size(bytes: Long): String = Formatter.formatFileSize(App.it, bytes)
fun speed(perSecond: Long) = if (perSecond > 0) size(perSecond) + "/s" else "–"
fun ago(time: Long, now: Long = System.currentTimeMillis()): String {
    val minutes = (now - time) / 60_000
    return when {
        minutes < 1 -> tr("just now", "baru sahaja")
        minutes < 60 -> tr("$minutes min ago", "$minutes minit lalu")
        minutes < 24 * 60 -> tr("${minutes / 60} h ago", "${minutes / 60} jam lalu")
        minutes < 48 * 60 -> tr("yesterday", "semalam")
        minutes < 7 * 24 * 60 -> tr("${minutes / (24 * 60)} days ago", "${minutes / (24 * 60)} hari lalu")
        else -> java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(time))
    }
}
fun number(n: Long): String = String.format(Locale.getDefault(), "%,d", n)
fun duration(s: Long): String = when {
    s >= 3600 -> tr("${s / 3600}h ${s % 3600 / 60}m", "${s / 3600}j ${s % 3600 / 60}m")
    s >= 60 -> "${s / 60}m ${s % 60}s"
    else -> "${s}s"
}
/** "Finished in 23 seconds"; `null` for downloads from before this was timed. */
fun finishedIn(d: Download): String? {
    if (d.took <= 0) return null
    val s = ((d.took + 500) / 1000).coerceAtLeast(1)
    val time = when {
        s < 60 -> count(s.toInt(), "second", "saat")
        s < 3600 -> "${s / 60} min" + if (s % 60 > 0) " ${s % 60} " + tr("sec", "saat") else ""
        else -> "${s / 3600} " + tr("h", "jam") + " ${s % 3600 / 60} min"
    }
    return tr("Finished in ", "Siap dalam ") + time
}

fun Context.copy(text: String) = getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
fun Context.shareText(text: String) = startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))

/** Asks Android to open links from every app here; `null` when it already does, or cannot. */
@Composable
fun offerDefaultBrowser(): (() -> Unit)? {
    val context = LocalContext.current
    if (Build.VERSION.SDK_INT < 29) {
        // Android 9 can only be sent to its own list of default apps.
        fun ours() = context.packageManager.resolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == context.packageName
        var ours by remember { mutableStateOf(ours()) }
        LifecycleResumeEffect(Unit) { ours = ours(); onPauseOrDispose {} }
        return if (ours) null else { -> runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) } }
    }
    val roles = remember { context.getSystemService(RoleManager::class.java) }
    var held by remember { mutableStateOf(roles.isRoleHeld(RoleManager.ROLE_BROWSER)) }
    // Also changes in the system's own settings.
    LifecycleResumeEffect(Unit) { held = roles.isRoleHeld(RoleManager.ROLE_BROWSER); onPauseOrDispose {} }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        held = roles.isRoleHeld(RoleManager.ROLE_BROWSER)
        // After two refusals Android stops asking, so go where it can be set.
        if (!held && r.resultCode != Activity.RESULT_OK) runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) }
    }
    return if (held || !roles.isRoleAvailable(RoleManager.ROLE_BROWSER)) null else { -> ask.launch(roles.createRequestRoleIntent(RoleManager.ROLE_BROWSER)) }
}

@Composable
fun Action(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) =
    IconButton(onClick, enabled = enabled) { Icon(icon, label) }

/** A sheet from below, that scrolls where the screen is too short for it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { Column(Modifier.verticalScroll(rememberScrollState()), content = content) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Bar(title: String, onBack: () -> Unit, back: ImageVector = Icons.Back, actions: @Composable RowScope.() -> Unit = {}) = Painted { TopAppBar(
    title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    navigationIcon = { Action(back, tr("Back", "Kembali"), onClick = onBack) },
    actions = actions,
    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
) }
