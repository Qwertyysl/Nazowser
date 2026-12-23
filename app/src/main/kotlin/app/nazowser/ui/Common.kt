package app.nazowser.ui

import android.app.Activity
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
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
import java.util.Locale

fun size(bytes: Long): String = Formatter.formatFileSize(App.it, bytes)
fun speed(perSecond: Long) = if (perSecond > 0) size(perSecond) + "/s" else "–"
fun ago(time: Long, now: Long = System.currentTimeMillis()): String {
    val minutes = (now - time) / 60_000
    return when {
        minutes < 1 -> "baru sahaja"
        minutes < 60 -> "$minutes minit lalu"
        minutes < 24 * 60 -> "${minutes / 60} jam lalu"
        minutes < 48 * 60 -> "semalam"
        minutes < 7 * 24 * 60 -> "${minutes / (24 * 60)} hari lalu"
        else -> java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(time))
    }
}
fun number(n: Long): String = String.format(Locale.getDefault(), "%,d", n)
fun duration(s: Long): String = when {
    s >= 3600 -> "${s / 3600}j ${s % 3600 / 60}m"
    s >= 60 -> "${s / 60}m ${s % 60}s"
    else -> "${s}s"
}

fun Context.copy(text: String) = getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
fun Context.shareText(text: String) = startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))

/** Asks Android to open links from every app here; `null` when it already does, or cannot. */
@Composable
fun offerDefaultBrowser(): (() -> Unit)? {
    val context = LocalContext.current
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
fun Bar(title: String, onBack: () -> Unit, back: ImageVector = Icons.Back, actions: @Composable RowScope.() -> Unit = {}) = TopAppBar(
    title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    navigationIcon = { Action(back, "Kembali", onClick = onBack) },
    actions = actions,
    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
)
