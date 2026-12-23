package app.nazowser.web

import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient
import app.nazowser.core.tr

/** WebView leaves printing to the app; this hands pages to Android's print screen, which also saves PDFs. */
object Printer {
    private var frame: WebView? = null

    fun print(view: NazoWebView, title: String) {
        if (view.printing) return
        view.printing = true
        if (!start(view, title) { view.printing = false }) view.printing = false
    }

    /** Prints a part of a page, such as a frame, or a window that was only written into. */
    fun print(html: String, base: String, title: String) {
        val context = Tabs.activity ?: return
        // Kept in a field or it would be collected before it is done.
        frame?.destroy()
        val view = WebView(context).also { frame = it }
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, url: String?) {
                v.webViewClient = WebViewClient()
                start(v, title) { if (frame == v) { frame = null; v.destroy() } }
            }
            override fun shouldInterceptRequest(v: WebView, r: android.webkit.WebResourceRequest) = Blocker.intercept(null, r)
        }
        view.loadDataWithBaseURL(base, html, "text/html", "utf-8", null)
    }

    private fun start(view: WebView, title: String, done: () -> Unit): Boolean {
        val manager = Tabs.activity?.getSystemService(PrintManager::class.java) ?: return false
        val inner = view.createPrintDocumentAdapter(title)
        return runCatching {
            manager.print(title, object : PrintDocumentAdapter() {
                override fun onStart() = inner.onStart()
                override fun onLayout(old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal, reply: LayoutResultCallback, extras: Bundle?) = inner.onLayout(old, new, cancel, reply, extras)
                override fun onWrite(pages: Array<PageRange>, to: ParcelFileDescriptor, cancel: CancellationSignal, reply: WriteResultCallback) = inner.onWrite(pages, to, cancel, reply)
                override fun onFinish() { inner.onFinish(); done() }
            }, null)
        }.onFailure { Prompts.message.value = tr("This phone cannot print", "Telefon ini tak dapat mencetak") }.isSuccess
    }
}
