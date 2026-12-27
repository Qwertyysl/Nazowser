package app.nazowser.core

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.Executors

data class Page(val url: String, val title: String, val time: Long = 0)
data class Dial(val id: Long, val title: String, val url: String, val color: Int)
/** A calculation the user saved; `text` as in [Calc]. */
data class Formula(val id: Long, val name: String, val text: String)
data class SavedTab(val id: Long, val url: String, val title: String)

/** History, bookmarks, speed dial, open tabs and counts. */
/** What to key in, and how many packs there are to count by hand. */
private const val COTRA_WET = "single pack = bil single pack / 5\nfizikal single pack = bil single pack / 50\ntwinpack = bil twinpack / 10\nfizikal twinpack = bil twinpack / 50\n" +
    "baki single pack = baki(bil single pack, 5)\nbaki fizikal single pack = baki(bil single pack, 50)\nbaki twinpack = baki(bil twinpack, 10)\nbaki fizikal twinpack = baki(bil twinpack, 50)"
private const val COTRA_WET_4 = "single pack = bil single pack / 5\ntwinpack = bil twinpack / 10\nbaki single pack = baki(bil single pack, 5)\nbaki twinpack = baki(bil twinpack, 10)"

object Db {
    private lateinit var helper: SQLiteOpenHelper
    val db: SQLiteDatabase get() = helper.writableDatabase
    /** Runs writes in order, off the main thread. */
    val io = Executors.newSingleThreadExecutor { Thread(it, "db") }

    val dials = MutableStateFlow<List<Dial>>(emptyList())
    val bookmarks = MutableStateFlow<List<Page>>(emptyList())
    val formulas = MutableStateFlow<List<Formula>>(emptyList())

    fun init(context: Context) {
        helper = object : SQLiteOpenHelper(context, "nazowser.db", null, 7) {
            override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL("CREATE TABLE history(url TEXT PRIMARY KEY, title TEXT NOT NULL, time INTEGER NOT NULL, visits INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX history_time ON history(time)")
                db.execSQL("CREATE TABLE bookmarks(url TEXT PRIMARY KEY, title TEXT NOT NULL, time INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE dials(id INTEGER PRIMARY KEY AUTOINCREMENT, pos INTEGER NOT NULL, title TEXT NOT NULL, url TEXT NOT NULL, color INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE tabs(id INTEGER PRIMARY KEY, pos INTEGER NOT NULL, url TEXT NOT NULL, title TEXT NOT NULL)")
                db.execSQL(
                    "CREATE TABLE downloads(id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT NOT NULL, name TEXT NOT NULL, mime TEXT NOT NULL, " +
                        "file TEXT NOT NULL, headers TEXT NOT NULL, connections INTEGER NOT NULL, total INTEGER NOT NULL, done INTEGER NOT NULL, " +
                        "normal INTEGER NOT NULL, boosted INTEGER NOT NULL, state TEXT NOT NULL, error TEXT, time INTEGER NOT NULL)"
                )
                onUpgrade(db, 1, 7)
                listOf(
                    Triple("YouTube", "https://m.youtube.com/", 0xFFE53935), Triple("Google", "https://www.google.com/", 0xFF1E88E5),
                    Triple("Facebook", "https://m.facebook.com/", 0xFF3949AB), Triple("WhatsApp", "https://web.whatsapp.com/", 0xFF00897B),
                    Triple("Shopee", "https://shopee.com.my/", 0xFFF4511E), Triple("TikTok", "https://www.tiktok.com/", 0xFF424242),
                    Triple("Reddit", "https://www.reddit.com/", 0xFFFB8C00), Triple("Wikipedia", "https://ms.wikipedia.org/", 0xFF546E7A),
                ).forEachIndexed { i, (t, u, c) ->
                    db.execSQL("INSERT INTO dials(pos,title,url,color) VALUES(?,?,?,?)", arrayOf<Any>(i, t, u, c.toInt()))
                }
            }
            override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
                if (old < 2) db.execSQL("CREATE TABLE stats(day INTEGER NOT NULL, kind TEXT NOT NULL, name TEXT NOT NULL, n INTEGER NOT NULL, PRIMARY KEY(day,kind,name)) WITHOUT ROWID")
                if (old < 3) db.execSQL("CREATE TABLE formulas(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, text TEXT NOT NULL)")
                // The supplier bills pieces, the shop keys in packs.
                if (old < 4) db.execSQL("INSERT INTO formulas(name,text) SELECT ?1,?2 WHERE NOT EXISTS (SELECT 1 FROM formulas WHERE name=?1 COLLATE NOCASE)", arrayOf(
                    "Cotra Wet", COTRA_WET,
                ))
                // Only where it is still as it came: the user may have made it their own.
                if (old == 4) db.execSQL("UPDATE formulas SET text=? WHERE text=?", arrayOf(COTRA_WET, COTRA_WET_4))
                if (old < 6) db.execSQL("CREATE TABLE inputs(site TEXT NOT NULL, field TEXT NOT NULL, value TEXT NOT NULL, n INTEGER NOT NULL, last INTEGER NOT NULL, PRIMARY KEY(site,field,value)) WITHOUT ROWID")
                if (old < 7) db.execSQL("ALTER TABLE downloads ADD COLUMN took INTEGER NOT NULL DEFAULT 0")
            }
        }
        io.execute { loadDials(); loadBookmarks(); loadFormulas() }
    }

    fun <T> query(sql: String, vararg args: String, row: (Cursor) -> T): List<T> =
        db.rawQuery(sql, args).use { c -> buildList { while (c.moveToNext()) add(row(c)) } }

    private fun page(c: Cursor) = Page(c.getString(0), c.getString(1), c.getLong(2))

    // History

    fun visit(url: String, title: String) = io.execute {
        db.execSQL(
            // Not "ON CONFLICT ... DO UPDATE": Android 9 and 10 do not know it.
            "INSERT OR REPLACE INTO history VALUES(?1,?2,?3,1+IFNULL((SELECT visits FROM history WHERE url=?1),0))",
            arrayOf<Any>(url, title, System.currentTimeMillis()),
        )
    }
    fun retitle(url: String, title: String) = io.execute { db.execSQL("UPDATE history SET title=? WHERE url=?", arrayOf(title, url)) }
    fun history(match: String): List<Page> = query(
        "SELECT url,title,time FROM history WHERE url LIKE ?1 ESCAPE '\\' OR title LIKE ?1 ESCAPE '\\' ORDER BY time DESC LIMIT 500", like(match), row = ::page,
    )
    fun suggest(match: String): List<Page> = query(
        "SELECT url,title,0 FROM (SELECT url,title,1000000 AS w FROM bookmarks UNION ALL SELECT url,title,visits AS w FROM history) " +
            "WHERE url LIKE ?1 ESCAPE '\\' OR title LIKE ?1 ESCAPE '\\' GROUP BY url ORDER BY MAX(w) DESC LIMIT 8", like(match), row = ::page,
    )
    fun forget(url: String) = io.execute { db.delete("history", "url=?", arrayOf(url)) }
    fun clearHistory() = io.execute { db.delete("history", null, null) }
    private fun like(s: String) = "%" + s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

    // Bookmarks

    private fun loadBookmarks() { bookmarks.value = query("SELECT url,title,time FROM bookmarks ORDER BY time DESC", row = ::page) }
    fun bookmark(url: String, title: String) = io.execute {
        db.execSQL("INSERT OR REPLACE INTO bookmarks VALUES(?,?,?)", arrayOf<Any>(url, title, System.currentTimeMillis()))
        loadBookmarks()
    }
    fun unbookmark(url: String) = io.execute { db.delete("bookmarks", "url=?", arrayOf(url)); loadBookmarks() }

    // What is typed into fields

    fun learnInput(site: String, field: String, value: String) = io.execute { learnInput(site, field, value, System.currentTimeMillis()) }
    fun learnInput(site: String, field: String, value: String, now: Long) = transaction {
        db.execSQL("INSERT OR REPLACE INTO inputs VALUES(?1,?2,?3,1+IFNULL((SELECT n FROM inputs WHERE site=?1 AND field=?2 AND value=?3),0),?4)", arrayOf<Any>(site, field, value, now))
        // Names and remarks that differ each time must not push out the usual ones.
        for (usual in 0..1) db.execSQL(
            "DELETE FROM inputs WHERE site=?1 AND field=?2 AND (n>1)=?3 AND last<(SELECT last FROM inputs WHERE site=?1 AND field=?2 AND (n>1)=?3 ORDER BY last DESC LIMIT 1 OFFSET 39)",
            arrayOf<Any>(site, field, usual),
        )
        db.execSQL("DELETE FROM inputs WHERE last<?1-CASE WHEN n>1 THEN 31536000000 ELSE 5184000000 END", arrayOf<Any>(now))
    }
    /** What was typed there at least twice; often and lately comes first. */
    fun inputs(site: String, field: String, now: Long = System.currentTimeMillis()): List<String> =
        db.rawQuery("SELECT value FROM inputs WHERE site=?1 AND field=?2 AND n>1 ORDER BY n/(1.0+(CAST(?3 AS INTEGER)-last)/1209600000.0) DESC, last DESC", arrayOf(site, field, "$now"))
            .use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
    fun forgetInput(site: String, field: String, value: String) = io.execute { db.delete("inputs", "site=? AND field=? AND value=?", arrayOf(site, field, value)) }
    /** In any field. */
    fun forgetInput(site: String, value: String) = io.execute { db.delete("inputs", "site=? AND value=?", arrayOf(site, value)) }
    fun clearInputs() = io.execute { db.delete("inputs", null, null) }

    // Speed dial

    private fun loadDials() {
        dials.value = query("SELECT id,title,url,color FROM dials ORDER BY pos,id") { Dial(it.getLong(0), it.getString(1), it.getString(2), it.getInt(3)) }
    }
    /** Adds a tile when `id` is 0, else changes it. */
    fun saveDial(d: Dial) = io.execute {
        val v = ContentValues().apply { put("title", d.title); put("url", d.url); put("color", d.color) }
        if (d.id == 0L) {
            v.put("pos", (dials.value.size + 1) * 1000)
            db.insert("dials", null, v)
        } else db.update("dials", v, "id=?", arrayOf("${d.id}"))
        loadDials()
    }
    fun removeDial(id: Long) = io.execute { db.delete("dials", "id=?", arrayOf("$id")); loadDials() }
    fun orderDials(list: List<Dial>) {
        dials.value = list
        io.execute {
            transaction { list.forEachIndexed { i, d -> db.execSQL("UPDATE dials SET pos=? WHERE id=?", arrayOf<Any>(i, d.id)) } }
        }
    }

    // Formulas

    private fun loadFormulas() { formulas.value = query("SELECT id,name,text FROM formulas ORDER BY name COLLATE NOCASE") { Formula(it.getLong(0), it.getString(1), it.getString(2)) } }
    /** Adds a formula when `id` is 0, else changes it. */
    fun saveFormula(f: Formula) = io.execute {
        val v = ContentValues().apply { put("name", f.name); put("text", f.text) }
        if (f.id == 0L) db.insert("formulas", null, v) else db.update("formulas", v, "id=?", arrayOf("${f.id}"))
        loadFormulas()
    }
    fun removeFormula(id: Long) = io.execute { db.delete("formulas", "id=?", arrayOf("$id")); loadFormulas() }

    // Tabs

    fun saveTabs(tabs: List<SavedTab>) = io.execute {
        transaction {
            db.delete("tabs", null, null)
            tabs.forEachIndexed { i, t -> db.execSQL("INSERT INTO tabs VALUES(?,?,?,?)", arrayOf<Any>(t.id, i, t.url, t.title)) }
        }
    }
    fun tabs(): List<SavedTab> = query("SELECT id,url,title FROM tabs ORDER BY pos") { SavedTab(it.getLong(0), it.getString(1), it.getString(2)) }

    inline fun transaction(body: () -> Unit) {
        db.beginTransaction()
        try { body(); db.setTransactionSuccessful() } finally { db.endTransaction() }
    }
}
