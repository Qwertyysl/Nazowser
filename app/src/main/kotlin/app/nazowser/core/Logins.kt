package app.nazowser.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import app.nazowser.App
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** `site`: scheme, host and port, as the engine tells them. `at`: when it was last used. */
data class Login(val site: String, val user: String, val word: String, val at: Long = System.currentTimeMillis()) {
    override fun toString() = "Login"
}

/**
 * Names and passwords, in this app and nowhere else: one encrypted file, in the
 * folder that Android never copies to a backup or to another phone. The key is
 * made in the phone's own key store, which does not give it out, not even to us.
 */
object Logins {
    class Kept(val all: List<Login> = emptyList(), val never: Set<String> = emptySet(), val broken: Boolean = false)

    /** Takes the place of the phone's key store in tests, which have none. */
    interface Seal {
        fun close(plain: ByteArray): ByteArray
        fun open(sealed: ByteArray): ByteArray
        fun forget()
    }
    var seal: Seal = Keystore

    private val io = Executors.newSingleThreadExecutor()
    private val state = MutableStateFlow<Kept?>(null)
    /** Null until something first asks for it. */
    val flow: StateFlow<Kept?> get() = state
    internal val file get() = File(App.it.noBackupFilesDir, "logins")

    fun load(then: (Kept) -> Unit = {}) = io.execute { val k = read(); App.it.mainExecutor.execute { then(k) } }

    /** In place of the one with the same name on that site, or of `old`. */
    fun save(login: Login, old: Login? = null, done: (Boolean) -> Unit = {}) =
        change(done) { Kept(all.filterNot { it.same(login) || old != null && it.same(old) } + login, never - login.site) }
    fun delete(login: Login) = change { Kept(all.filterNot { it.same(login) }, never) }
    fun never(site: String, on: Boolean) = change { Kept(all, if (on) never + site else never - site) }

    /** Also the way out when the file can no longer be read. */
    fun clear() = io.execute {
        AtomicFile(file).delete()
        runCatching { seal.forget() }
        state.value = Kept()
    }

    private fun Login.same(other: Login) = site == other.site && user == other.user

    private fun change(done: (Boolean) -> Unit = {}, to: Kept.() -> Kept) = io.execute {
        val now = read()
        // What cannot be read now may be readable later, so it is never written over.
        val ok = !now.broken && runCatching { now.to().also(::write) }.onSuccess { state.value = it }.isSuccess
        App.it.mainExecutor.execute { done(ok) }
    }

    private fun read(): Kept {
        state.value?.takeIf { !it.broken }?.let { return it }
        val from = AtomicFile(file)
        val kept = runCatching {
            // Also finds the copy that a write cut short has left.
            val bytes = try { from.readFully() } catch (_: java.io.FileNotFoundException) { null }
            if (bytes == null) Kept() else parse(seal.open(bytes).decodeToString())
        }.getOrElse { Kept(broken = true) }
        state.value = kept
        return kept
    }

    private fun write(k: Kept) {
        val logins = JSONArray(k.all.map { JSONObject().put("site", it.site).put("user", it.user).put("word", it.word).put("at", it.at) })
        val bytes = seal.close(JSONObject().put("logins", logins).put("never", JSONArray(k.never)).toString().encodeToByteArray())
        val to = AtomicFile(file)
        val out = to.startWrite()
        try { out.write(bytes); to.finishWrite(out) } catch (e: Exception) { to.failWrite(out); throw e }
    }

    private fun parse(json: String): Kept {
        val o = JSONObject(json)
        val logins = o.getJSONArray("logins")
        val never = o.getJSONArray("never")
        return Kept(
            List(logins.length()) { i -> logins.getJSONObject(i).run { Login(getString("site"), getString("user"), getString("word"), getLong("at")) } },
            List(never.length(), never::getString).toSet(),
        )
    }

    /** For tests: as if the app had been started again. */
    internal fun restart() = io.submit { state.value = null }.get()

    /**
     * Not tied to the screen lock: such keys are lost when the lock changes, and
     * on Android 12 to 14 also when they should not be.
     */
    private object Keystore : Seal {
        private const val NAME = "logins"
        private const val IV = 12
        private val about = "nazowser logins 1".encodeToByteArray()
        private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        private fun make(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build(),
            )
            generateKey()
        }
        private fun cipher() = Cipher.getInstance("AES/GCM/NoPadding")

        override fun close(plain: ByteArray): ByteArray {
            val c = cipher()
            c.init(Cipher.ENCRYPT_MODE, store().getKey(NAME, null) ?: make())
            c.updateAAD(about)
            val iv = c.iv
            check(iv.size == IV)
            return iv + c.doFinal(plain)
        }
        override fun open(sealed: ByteArray): ByteArray {
            val c = cipher()
            c.init(Cipher.DECRYPT_MODE, checkNotNull(store().getKey(NAME, null)), GCMParameterSpec(128, sealed, 0, IV))
            c.updateAAD(about)
            return c.doFinal(sealed, IV, sealed.size - IV)
        }
        override fun forget() = store().deleteEntry(NAME)
    }
}
