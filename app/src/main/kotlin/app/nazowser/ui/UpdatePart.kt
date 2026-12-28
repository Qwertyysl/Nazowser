package app.nazowser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.nazowser.BuildConfig
import app.nazowser.core.Prefs
import app.nazowser.core.Settings
import app.nazowser.core.Updates
import app.nazowser.core.Updates.State
import app.nazowser.core.tr
import androidx.lifecycle.compose.LifecycleStartEffect

/** The version, a newer one if there is one, and what changed in each. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun UpdatePart(p: Prefs) {
    val now by Updates.now.collectAsState()
    val c = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val newer = now.newer
    LifecycleStartEffect(Unit) { Updates.look(); onStopOrDispose {} }
    Card {
        Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Icon(if (newer == null) Icons.Check else Icons.Update, null, Modifier.size(28.dp), tint = c.primary)
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        newer != null -> tr("Nazowser ${newer.version} is out", "Nazowser ${newer.version} dah keluar")
                        now.state == State.CHECKING -> tr("Looking for updates…", "Mencari kemas kini…")
                        now.checked > 0 -> tr("This is the newest version", "Ini versi terbaharu")
                        else -> tr("Not checked yet", "Belum disemak")
                    }, style = type.titleMedium,
                )
                Text(tr("You have ${BuildConfig.VERSION_NAME}", "Kau pakai ${BuildConfig.VERSION_NAME}") + if (newer != null) " · " + size(newer.size) else if (now.checked > 0) " · " + tr("checked ${ago(now.checked)}", "disemak ${ago(now.checked)}") else "", style = type.bodySmall, color = c.onSurfaceVariant)
            }
        }
        if (newer != null && now.state == State.LOADING) Column(Modifier.padding(16.dp, 4.dp)) {
            LinearWavyProgressIndicator({ if (newer.size > 0) now.done.toFloat() / newer.size else 0f }, Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Text("${size(now.done)} / ${size(newer.size)}", Modifier.weight(1f), style = type.bodySmall)
                Text("${if (newer.size > 0) now.done * 100 / newer.size else 0}%", Modifier.weight(1f), textAlign = TextAlign.Center, style = type.bodySmall)
                Text(speed(now.speed), Modifier.weight(1f), textAlign = TextAlign.End, style = type.bodySmall)
            }
            Text(tr("You can go on browsing meanwhile.", "Kau boleh terus melayari web sementara ini."), Modifier.padding(top = 4.dp), style = type.bodySmall, color = c.onSurfaceVariant)
        }
        if (now.state == State.CHECKING || now.state == State.INSTALLING) LinearWavyProgressIndicator(Modifier.fillMaxWidth().padding(16.dp, 4.dp))
        now.error?.let { Text(it, Modifier.padding(16.dp, 4.dp), style = type.bodyMedium, color = c.error) }
        Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp, Alignment.End)) {
            // Always there: another version may have come out since this one was found or fetched.
            if (now.state != State.LOADING) OutlinedButton(Updates::checkNow, enabled = now.state == State.IDLE || now.state == State.READY) { Text(tr("Refresh", "Semak semula")) }
            when (now.state) {
                State.LOADING -> TextButton(Updates::cancel) { Text(tr("Cancel", "Batal")) }
                State.READY, State.INSTALLING -> Button(Updates::install, enabled = now.state == State.READY) { Text(tr("Install", "Pasang")) }
                else -> if (newer != null) Button(Updates::download, enabled = now.state == State.IDLE) { Text(tr("Download", "Muat turun")) }
            }
        }
        if (now.state == State.READY) Hint(tr("Android closes the app for a moment to put the new version in. Your tabs come back when you open it again.", "Android tutup app sekejap untuk masukkan versi baharu. Tab kau kembali bila app dibuka semula."))
        Toggle(tr("Look once a day", "Semak sekali sehari"), tr("Asks GitHub, where the app is published", "Bertanya kepada GitHub, tempat app diterbitkan"), p.updates) { Settings.update { copy(updates = it) } }
    }
    // What is new, and what is new in the one in use; nobody needs the ones before.
    now.releases.filter { it == newer || it.version == BuildConfig.VERSION_NAME }.forEach { r ->
        Card {
            Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp, 16.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(r.version, Modifier.weight(1f), style = type.titleMedium)
                Text(if (r.version == BuildConfig.VERSION_NAME) tr("You have this", "Kau pakai ini") else r.date, style = type.bodySmall, color = if (r.version == BuildConfig.VERSION_NAME) c.primary else c.onSurfaceVariant)
            }
            Notes(r.notes)
        }
    }
}

/** Headings, points and plain lines are all that our notes use. */
@Composable
private fun Notes(text: String) = Column(Modifier.padding(16.dp, 0.dp, 16.dp, 10.dp), Arrangement.spacedBy(4.dp)) {
    val type = MaterialTheme.typography
    text.lines().map { it.trim().replace("**", "").replace("`", "") }.filter { it.isNotEmpty() }.forEach { line ->
        when {
            line.startsWith("#") -> Text(line.trimStart('#', ' '), Modifier.padding(top = 4.dp), style = type.titleSmall)
            line.startsWith("- ") || line.startsWith("* ") -> Row { Text("•", Modifier.padding(end = 8.dp), style = type.bodyMedium); Text(line.drop(2), style = type.bodyMedium) }
            else -> Text(line, style = type.bodyMedium)
        }
    }
}
