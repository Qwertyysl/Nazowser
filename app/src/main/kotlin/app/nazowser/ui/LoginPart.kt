package app.nazowser.ui

import android.os.Build
import android.os.SystemClock
import android.content.Intent
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import app.nazowser.core.Login
import app.nazowser.core.Logins
import app.nazowser.core.Prefs
import app.nazowser.core.Settings
import app.nazowser.core.tr
import app.nazowser.web.Prompts
import app.nazowser.web.SignIn
import app.nazowser.web.Tab
import kotlinx.coroutines.delay

/** The phone's own screen lock: finger, face, or its PIN, pattern or password. */
object Lock {
    /** Replaced in tests, where nobody can answer. */
    var ask: (Activity, (Boolean) -> Unit) -> Unit = ::system

    fun has(context: Context) = context.getSystemService(KeyguardManager::class.java).isDeviceSecure

    private fun system(activity: Activity, done: (Boolean) -> Unit) {
        // There is nothing to ask for; the screen says so.
        if (!has(activity)) return done(true)
        // Before Android 11 the box for a finger has no way to a PIN. The lock screen itself takes either.
        if (Build.VERSION.SDK_INT < 30) {
            val screen = activity.getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent(tr("See saved passwords", "Lihat kata laluan"), null)
            if (screen == null || activity !is ComponentActivity) return done(false)
            var launcher: ActivityResultLauncher<Intent>? = null
            // A name of its own each time: an answer that came too late must not open anything the next time.
            launcher = activity.activityResultRegistry.register("lock-${SystemClock.elapsedRealtimeNanos()}", ActivityResultContracts.StartActivityForResult()) { launcher?.unregister(); done(it.resultCode == Activity.RESULT_OK) }
            return launcher.launch(screen)
        }
        BiometricPrompt.Builder(activity)
            .setTitle(tr("See saved passwords", "Lihat kata laluan"))
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL)
            .build()
            .authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = done(true)
                override fun onAuthenticationError(code: Int, message: CharSequence) = done(false)
            })
    }
}

/** `https://` says nothing to most; its absence, or a port, does. */
private fun name(site: String) = site.removePrefix("https://")

@Composable
fun LoginPart(p: Prefs) {
    val activity = LocalActivity.current
    val kept by Logins.flow.collectAsState()
    var open by remember { mutableStateOf(false) }
    /** Being changed; one without a site is new. */
    var editing by remember { mutableStateOf<Login?>(null) }
    var deleting by remember { mutableStateOf<Login?>(null) }
    var clearing by remember { mutableStateOf(false) }
    // Not in pictures of the screen, nor in the list of recent apps.
    DisposableEffect(activity) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    LifecycleStartEffect(Unit) { onStopOrDispose { open = false; editing = null } }

    editing?.let { return Edit(it) { editing = null } }
    Card {
        Toggle(
            tr("Save and fill in passwords", "Simpan dan isi kata laluan"),
            tr("When you sign in to a site, Nazowser asks whether to keep the password. While this is on, the phone's own autofill, such as Google's, is not used in Nazowser", "Bila kau log masuk ke satu laman, Nazowser tanya nak simpan kata laluan atau tidak. Bila ini hidup, autofill telefon macam Google tak digunakan dalam Nazowser"),
            p.logins,
        ) { Settings.update { copy(logins = it) } }
        if (p.logins) Toggle(
            tr("Sign in with one tap", "Log masuk dengan satu tekan"),
            tr("Tapping a saved password also presses the sign-in button. If something else has to be filled in first, it leaves that to you", "Tekan kata laluan yang disimpan, butang log masuk terus ditekan sekali. Kalau ada benda lain perlu diisi dulu, bahagian itu kau yang isi"),
            p.enterLogins,
        ) { Settings.update { copy(enterLogins = it) } }
    }
    val all = kept
    if (!open || all == null) Card {
        Link(tr("Saved passwords", "Kata laluan disimpan"), tr("Opens with your screen lock", "Buka dengan kunci skrin telefon")) {
            if (activity != null) Lock.ask(activity) { if (it) { open = true; Logins.load() } }
        }
    } else {
        if (activity != null && !Lock.has(activity)) Card { Hint(tr("This phone has no screen lock, so anyone who holds it can see these.", "Telefon ini tiada kunci skrin, jadi sesiapa yang pegang boleh tengok semua ini.")) }
        if (all.broken) Card {
            Hint(tr("What was saved cannot be read on this phone now. Close the app and try again. If that does not help, start over.", "Apa yang disimpan tak dapat dibaca sekarang. Tutup app dan cuba lagi. Kalau tak jadi juga, mula semula."))
            TextButton({ clearing = true }, Modifier.padding(horizontal = 8.dp)) { Text(tr("Start over", "Mula semula")) }
        } else {
            Card {
                if (all.all.isEmpty()) Hint(tr("Nothing saved yet.", "Belum ada yang disimpan."))
                all.all.sortedWith(compareBy({ name(it.site).lowercase() }, { it.user.lowercase() })).forEach { Entry(it, { editing = it }) { deleting = it } }
                TextButton({ editing = Login("", "", "") }, Modifier.padding(horizontal = 8.dp)) { Text(tr("Add a password", "Tambah kata laluan")) }
            }
            if (all.never.isNotEmpty()) Card {
                Text(tr("Never asked on", "Tak akan ditanya di"), Modifier.padding(16.dp, 8.dp))
                all.never.sorted().forEach { site -> Host(name(site), tr("Ask again on ${name(site)}", "Tanya semula di ${name(site)}")) { Logins.never(site, false) } }
            }
        }
    }
    Hint(tr(
        "Kept encrypted in this app only, never in an account or the phone's backup. If you uninstall Nazowser, clear its data or lose the phone, they are gone.",
        "Disimpan bersulit dalam app ini sahaja, tiada dalam mana-mana akaun atau sandaran telefon. Kalau Nazowser dibuang, datanya dipadam atau telefon hilang, semuanya hilang.",
    ))
    deleting?.let { l ->
        AskDialog(tr("The password of ${l.user.ifEmpty { tr("no name", "tanpa nama") }} for ${name(l.site)} will be gone for good.", "Kata laluan ${l.user.ifEmpty { "tanpa nama" }} untuk ${name(l.site)} akan hilang terus."), tr("Delete password?", "Padam kata laluan?"), tr("Delete", "Padam"), tr("Cancel", "Batal")) {
            deleting = null
            if (it) Logins.delete(l)
        }
    }
    if (clearing) AskDialog(tr("All saved passwords will be gone for good.", "Semua kata laluan yang disimpan akan hilang terus."), tr("Start over?", "Mula semula?"), tr("Delete all", "Padam semua"), tr("Cancel", "Batal")) { clearing = false; if (it) Logins.clear() }
}

@Composable
private fun Entry(l: Login, onEdit: () -> Unit, onDelete: () -> Unit) {
    var open by remember(l) { mutableStateOf(false) }
    val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) tr("Hide password", "Sorok kata laluan") else tr("Show password", "Tunjuk kata laluan")) { open = !open }.padding(16.dp, 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name(l.site), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(l.user.ifEmpty { tr("No user name", "Tiada nama pengguna") }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            }
            Icon(if (open) Icons.Up else Icons.Down, null, tint = c.onSurfaceVariant)
        }
        if (open) {
            Text(l.word, Modifier.padding(top = 8.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium)
            Row { TextButton(onEdit, contentPadding = PaddingValues(0.dp)) { Text(tr("Change", "Ubah")) }; TextButton(onDelete, Modifier.padding(start = 12.dp)) { Text(tr("Delete", "Padam"), color = c.error) } }
        }
    }
}

/** The site of an address, as the engine would name it. */
internal fun siteOf(address: String): String? {
    val u = Uri.parse(asAddress(address) ?: return null)
    val scheme = u.scheme?.lowercase()?.takeIf { it == "http" || it == "https" } ?: return null
    val host = u.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
    val port = u.port.takeIf { it > 0 && it != if (scheme == "http") 80 else 443 }
    return "$scheme://$host" + if (port != null) ":$port" else ""
}

@Composable
private fun Edit(old: Login, onClose: () -> Unit) {
    val new = old.site.isEmpty()
    var address by remember { mutableStateOf(old.site) }
    var user by remember { mutableStateOf(old.user) }
    var word by remember { mutableStateOf(old.word) }
    var shown by remember { mutableStateOf(false) }
    val site = if (new) siteOf(address) else old.site
    BackHandler(onBack = onClose)
    Card {
        Column(Modifier.padding(16.dp, 8.dp), Arrangement.spacedBy(10.dp)) {
            val plain = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false)
            if (new) OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text(tr("Site", "Laman")) }, placeholder = { Text("contoh.com") }, singleLine = true, keyboardOptions = plain.copy(keyboardType = KeyboardType.Uri))
            else Text(name(old.site), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text(tr("User name", "Nama pengguna")) }, singleLine = true, keyboardOptions = plain)
            OutlinedTextField(
                word, { word = it }, Modifier.fillMaxWidth(), label = { Text(tr("Password", "Kata laluan")) }, singleLine = true, keyboardOptions = plain.copy(keyboardType = KeyboardType.Password),
                visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = { TextButton({ shown = !shown }) { Text(if (shown) tr("Hide", "Sorok") else tr("Show", "Tunjuk")) } },
            )
            Row(Modifier.align(Alignment.End)) {
                TextButton(onClose) { Text(tr("Cancel", "Batal")) }
                Button({
                    Logins.save(Login(site!!, user.trim(), word), old.takeIf { !new }) { if (!it) Prompts.message.value = tr("The password could not be saved", "Kata laluan tak dapat disimpan") }
                    onClose()
                }, Modifier.padding(start = 8.dp), enabled = site != null && word.isNotEmpty()) { Text(tr("Save", "Simpan")) }
            }
        }
    }
}

/** Above the keyboard, while a sign-in form is on the page. */
@Composable
fun SignInRow(tab: Tab) {
    val s = tab.signIn?.takeIf { !tab.home && tab.keep == null } ?: return
    val c = MaterialTheme.colorScheme
    LazyRow(Modifier.fillMaxWidth().padding(end = 64.dp), contentPadding = PaddingValues(8.dp, 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(s.logins, key = { it.user }) { l ->
            Surface({ s.pick(l) }, Modifier, shape = CircleShape, color = c.primary, contentColor = c.onPrimary, shadowElevation = 3.dp) {
                Row(Modifier.heightIn(min = 40.dp).widthIn(max = 260.dp).padding(14.dp, 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Icon(Icons.Lock, if (Settings.now.enterLogins) tr("Sign in as", "Log masuk sebagai") else tr("Fill in the password of", "Isi kata laluan"), Modifier.size(16.dp))
                    Text(l.user.ifEmpty { tr("Saved password", "Kata laluan disimpan") }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                }
            }
        }
    }
}

/** After a sign-in. Does not hold up the page; unanswered, it goes away and nothing is kept. */
@Composable
fun KeepQuestion(tab: Tab) {
    val k = tab.keep?.takeIf { !tab.home } ?: return
    LaunchedEffect(k) { delay(60_000); if (tab.keep === k) tab.keep = null }
    val c = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().padding(12.dp), RoundedCornerShape(24.dp), c.surfaceContainerHigh, shadowElevation = 6.dp) {
        Column(Modifier.padding(16.dp, 14.dp, 16.dp, 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Lock, null, tint = c.primary)
                Column(Modifier.padding(start = 14.dp)) {
                    Text(if (k.old != null) tr("Update the saved password?", "Kemas kini kata laluan?") else tr("Save password?", "Simpan kata laluan?"), style = MaterialTheme.typography.titleMedium)
                    Text(listOf(k.login.user, name(k.login.site)).filter { it.isNotEmpty() }.joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    Text(tr("Stays in this app only", "Kekal dalam app ini sahaja"), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.End) {
                if (k.old == null) TextButton({ tab.keep = null; Logins.never(k.login.site, true) }) { Text(tr("Never here", "Jangan di sini")) }
                TextButton({ SignIn.answer(tab, k, false) }) { Text(tr("Not now", "Tak perlu")) }
                Button({ SignIn.answer(tab, k, true) }, Modifier.padding(start = 4.dp)) { Text(if (k.old != null) tr("Update", "Kemas kini") else tr("Save", "Simpan")) }
            }
        }
    }
}
