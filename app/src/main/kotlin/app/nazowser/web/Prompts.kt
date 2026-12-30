package app.nazowser.web

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import app.nazowser.App
import app.nazowser.core.tr
import app.nazowser.download.Download
import app.nazowser.download.Offer
import kotlinx.coroutines.flow.MutableStateFlow

/** Questions a page or the engine has for the user; the UI answers them. */
object Prompts {
    class Link(val url: String?, val image: String?, val title: String, val tab: Tab)
    data class Skipped(val category: String, val seconds: Int, val at: Long)
    class Ask(val text: String, val android: List<String>, val title: String = tr("Permission", "Kebenaran"), val yes: String = tr("Allow", "Benarkan"), val no: String = tr("Deny", "Tolak"), val answer: (Boolean) -> Unit)
    class Login(val host: String, val answer: (Pair<String, String>?) -> Unit)
    enum class Kind { ALERT, CONFIRM, PROMPT, LEAVE }
    /** A page's `alert`, `confirm` or `prompt`. The page stands still until it is answered. */
    class Dialog(val tab: Tab, val host: String, val kind: Kind, val text: String, val start: String, val answer: (String?) -> Unit)
    /** A download that began or, with `file`, is done. `more`: others that were done just before. */
    class Notice(val name: String, val file: Download? = null, val more: Int = 0)
    class Files(val intent: Intent, val done: (Array<Uri>?) -> Unit)

    val link = MutableStateFlow<Link?>(null)
    val skipped = MutableStateFlow<Skipped?>(null)
    val ask = MutableStateFlow<Ask?>(null)
    val files = MutableStateFlow<Files?>(null)
    val download = MutableStateFlow<Offer?>(null)
    val message = MutableStateFlow<String?>(null)
    val login = MutableStateFlow<Login?>(null)
    val dialog = MutableStateFlow<Dialog?>(null)
    val notice = MutableStateFlow<Notice?>(null)
    /** Site that tried to open a window by itself. */
    val popup = MutableStateFlow<String?>(null)

    fun files(done: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        val intent = params.createIntent()
        if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        files.value?.done?.invoke(null)
        files.value = Files(intent) { done.onReceiveValue(it); files.value = null }
        return true
    }

    fun permission(request: PermissionRequest) {
        val names = request.resources.mapNotNull {
            when (it) {
                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> tr("the microphone", "mikrofon") to Manifest.permission.RECORD_AUDIO
                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> tr("the camera", "kamera") to Manifest.permission.CAMERA
                else -> null
            }
        }
        // Protected media needs no permission from the system or the user.
        if (names.isEmpty()) {
            if (request.resources.all { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }) request.grant(request.resources) else request.deny()
            return
        }
        replace(Ask(names.joinToString(tr(" and ", " dan ")) { it.first }.let { tr("${request.origin.host} wants to use $it.", "${request.origin.host} mahu guna $it.") }, names.map { it.second }) { yes ->
            if (yes) request.grant(request.resources) else request.deny()
        })
    }

    fun location(origin: String, callback: GeolocationPermissions.Callback) =
        replace(Ask(tr("${hostOf(origin)} wants to know your location.", "${hostOf(origin)} mahu tahu lokasi kau."), listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) {
            callback.invoke(origin, it, false)
        })

    fun storage(permission: String, answer: (Boolean) -> Unit) =
        replace(Ask(tr("This Android version asks you first before an app may save files in the Download folder.", "Versi Android ini tanya kau dulu sebelum app boleh simpan fail dalam folder Download."), listOf(permission), answer = answer))

    fun resubmit(answer: (Boolean) -> Unit) =
        replace(Ask(tr("This page is the result of a form you sent. To reload it, the form has to be sent once more.", "Laman ini hasil daripada borang yang kau hantar. Untuk muat semula, borang itu perlu dihantar sekali lagi."), emptyList(), tr("Send the form again?", "Hantar semula borang?"), tr("Send", "Hantar"), tr("Cancel", "Batal"), answer))

    fun login(host: String, answer: (Pair<String, String>?) -> Unit) { login.value?.answer?.invoke(null); login.value = Login(host, answer) }

    fun dialog(d: Dialog) { dialog.value?.answer?.invoke(null); dialog.value = d }
    fun answer(d: Dialog, text: String?) { if (dialog.value === d) { dialog.value = null; d.answer(text) } }
    fun dropDialog(tab: Tab) { dialog.value?.let { if (it.tab === tab) answer(it, null) } }

    private fun replace(a: Ask) { ask.value?.answer?.invoke(false); ask.value = a }

    /** Links that belong to another app: `tel:`, `intent:`, `whatsapp:`... */
    fun external(url: String, tab: Tab) {
        val intent = runCatching { Intent.parseUri(url, Intent.URI_INTENT_SCHEME) }.getOrNull() ?: return
        // A page must not reach into parts of apps that are not meant for links.
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null
        intent.selector = null
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        intent.removeFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val fallback = intent.getStringExtra("browser_fallback_url")?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        replace(Ask(hostOf(tab.url).ifEmpty { tr("This page", "Laman ini") } + tr(" wants to open another app.", " mahu buka app lain."), emptyList()) { yes ->
            if (!yes) return@Ask
            try { App.it.startActivity(intent) } catch (_: ActivityNotFoundException) {
                if (fallback != null) tab.load(fallback) else message.value = tr("No app for this link", "Tiada app untuk pautan ini")
            } catch (_: SecurityException) { message.value = tr("That app cannot be opened", "App itu tidak boleh dibuka") }
        })
    }

    fun granted(permission: String) = App.it.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}
