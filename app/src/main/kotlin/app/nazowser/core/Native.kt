package app.nazowser.core

/** The Rust core, `rust/src/ffi.rs`. Every call may block; none throws. */
object Native {
    init { System.loadLibrary("nazocore") }

    @JvmStatic external fun loadFilters(dir: String): Boolean
    @JvmStatic external fun unpackFilters(dir: String, bundle: ByteArray, enabled: String): String?
    @JvmStatic external fun updateFilters(dir: String, sources: String): String?
    /** `null` allows, `""` blocks, anything else is a `data:` URL to answer with. */
    @JvmStatic external fun check(url: String, source: String, kind: String): String?
    @JvmStatic external fun cosmetics(url: String): String?
    @JvmStatic external fun scriptlets(url: String): String?
    @JvmStatic external fun genericCss(query: String): String?

    /** [url] is about to open: a JSON list of the sites its site has always needed. */
    @JvmStatic external fun expect(url: String): String?
    /** Finds the way to them, as far as the engine cannot. */
    @JvmStatic external fun warm(origins: String)
    @JvmStatic external fun loadHabits(file: String)
    @JvmStatic external fun saveHabits(file: String)
    @JvmStatic external fun forgetHabits()

    /** Returns an error message, or `null`. Pass `null` for the system's DNS. */
    @JvmStatic external fun setDns(server: String?): String?
    @JvmStatic external fun resetDns(): String?
    /** Milliseconds, or -1. */
    @JvmStatic external fun probeDns(server: String): Double
    @JvmStatic external fun endProbes()
    @JvmStatic external fun startProxy(): Int
    @JvmStatic external fun stopProxy()

    @JvmStatic external fun startDownload(id: Long, fd: Int, params: String): String?
    @JvmStatic external fun pauseDownload(id: Long)
    @JvmStatic external fun nudgeDownloads()
    @JvmStatic external fun removeDownload(id: Long)
    @JvmStatic external fun downloadStatus(id: Long): String?

    @JvmStatic external fun sponsorSegments(video: String, categories: String): String?
    @JvmStatic external fun shrinkImage(url: String, max: Int): String?
    @JvmStatic external fun fetchImage(url: String, original: String, headers: String, cache: String): ByteArray?
    /** Bytes that smaller images saved since the last call, estimated. */
    @JvmStatic external fun takeSaved(): Long
    /** As [fetchImage], from the compression service. */
    @JvmStatic external fun lightImage(url: String, max: Int, cache: String): ByteArray?
    @JvmStatic external fun trimCache(cache: String)
}
