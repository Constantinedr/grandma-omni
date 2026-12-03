package com.grandma.omni.calls.web

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** Downloads one page as text. Injectable so [WebSources] logic can be tested without network. */
internal fun interface PageFetcher {
    /** Returns the page body; throws an [IOException] (see the subclasses below) on failure. */
    @Throws(IOException::class)
    fun fetch(url: String): String
}

internal class HttpStatusException(val code: Int) : IOException("HTTP $code")
internal class PageTooLargeException(limit: Int) : IOException("Page larger than $limit bytes")
internal open class RedirectException(message: String) : IOException(message)

/** A same-site redirect that the fetcher's policy does not allow; [location] is where it pointed. */
internal class RedirectRefusedException(val location: String) : RedirectException("Redirect to $location refused")

/**
 * Plain GET with [HttpURLConnection]: honest User-Agent, 15 s connect/read timeouts, at most
 * [maxBytes] read, body decoded as UTF-8. Redirects are followed (at most [MAX_REDIRECTS]) but
 * only within the same site, so a redirect can never make the app read some other website, and
 * only to URLs that [allowRedirect] accepts (otherwise [RedirectRefusedException]).
 */
internal class HttpFetcher(
    private val connectTimeoutMillis: Int = 15_000,
    private val readTimeoutMillis: Int = 15_000,
    private val maxBytes: Int = 3 * 1024 * 1024,
    private val allowRedirect: (URL) -> Boolean = { true },
) : PageFetcher {

    override fun fetch(url: String): String {
        val original = URL(url)
        var current = original
        for (hop in 0..MAX_REDIRECTS) {
            val conn = current.openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = connectTimeoutMillis
                conn.readTimeout = readTimeoutMillis
                conn.requestMethod = "GET"
                conn.useCaches = false
                conn.setRequestProperty("User-Agent", USER_AGENT)
                conn.setRequestProperty("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.5")
                conn.setRequestProperty("Accept-Language", "el-GR,el;q=0.9,en;q=0.5")

                val code = conn.responseCode
                if (code in 300..399 && code != 304) {
                    val location = conn.getHeaderField("Location") ?: throw HttpStatusException(code)
                    val next = URL(current, location)
                    if (next.protocol != "https" && next.protocol != "http") throw RedirectException("Redirect to ${next.protocol}")
                    if (siteOf(next.host) != siteOf(original.host)) throw RedirectException("Redirect to ${next.host}")
                    if (!allowRedirect(next)) throw RedirectRefusedException(next.toString())
                    current = next
                    continue
                }
                if (code !in 200..299) throw HttpStatusException(code)
                val declared = conn.contentLengthLong
                if (declared > maxBytes) throw PageTooLargeException(maxBytes)
                return conn.inputStream.use { readCapped(it) }
            } finally {
                conn.disconnect()
            }
        }
        throw RedirectException("Too many redirects")
    }

    private fun readCapped(input: InputStream): String {
        val out = ByteArrayOutputStream(64 * 1024)
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) throw PageTooLargeException(maxBytes)
            out.write(buf, 0, n)
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    companion object {
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android) OmniApp/0.1 (personal call blocker)"
        const val MAX_REDIRECTS = 5

        /** "www.white-pages.gr" and "white-pages.gr" are the same site. */
        private fun siteOf(host: String?): String = host.orEmpty().lowercase().removePrefix("www.")
    }
}
