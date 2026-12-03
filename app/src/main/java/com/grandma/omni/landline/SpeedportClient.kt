package com.grandma.omni.landline

import android.net.Network
import org.json.JSONArray
import org.json.JSONException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Why a check of the router did not work (see [LandlineStatus]). */
internal class RouterException(val code: LandlineStatusCode) : Exception(code.name)

/**
 * Talks to the Cosmote Speedport Plus web interface the way its own pages do (tested against
 * the router at grandma's home, December 2026):
 *  - `GET /data/Login.json` shows the device name without logging in; we only send the password
 *    if it says "Speedport", so it never goes to some other router,
 *  - `POST /data/Login.json` with username/password logs in and sets a `session_id` cookie,
 *  - `GET /data/PhoneCalls.json` gives the call log; without a valid session it redirects.
 * The router ignores requests that do not look like they come from a browser, hence the headers.
 * Not thread-safe: [LandlineMonitor] serialises all use.
 */
internal class SpeedportClient {

    private var session: String? = null

    /** Logs in when needed and returns the call log, newest first. */
    @Throws(IOException::class, RouterException::class)
    fun fetchCallLog(network: Network?, password: String): List<LandlineCall> {
        if (session == null) login(network, password)
        val first = request(network, CALLS_PATH, CALLS_REFERER, form = null)
        if (first.code == HttpURLConnection.HTTP_OK) {
            val calls = RouterCallLog.parse(first.body)
            if (!calls.isNullOrEmpty()) return calls
        }
        // The session expired (the router redirects to its login page) or the log looks empty:
        // log in again once and trust that answer.
        login(network, password)
        val second = request(network, CALLS_PATH, CALLS_REFERER, form = null)
        if (second.code != HttpURLConnection.HTTP_OK) throw RouterException(LandlineStatusCode.BAD_RESPONSE)
        return RouterCallLog.parse(second.body) ?: throw RouterException(LandlineStatusCode.BAD_RESPONSE)
    }

    private fun login(network: Network?, password: String) {
        session = null
        val probe = request(network, LOGIN_PATH, LOGIN_REFERER, form = null)
        if (probe.code != HttpURLConnection.HTTP_OK || !probe.body.contains("Speedport")) {
            throw RouterException(LandlineStatusCode.NOT_SPEEDPORT)
        }
        val answer = request(
            network, LOGIN_PATH, LOGIN_REFERER,
            form = linkedMapOf("username" to USERNAME, "password" to password, "showpw" to "0"),
        )
        val vars = topLevelValues(answer.body)
        val newSession = answer.session
        if (vars["login"] == "success" && newSession != null) {
            session = newSession
            return
        }
        val locked = vars["login_locked"]
        if (!locked.isNullOrBlank() && locked != "0") throw RouterException(LandlineStatusCode.LOCKED)
        throw RouterException(LandlineStatusCode.WRONG_PASSWORD)
    }

    private class Response(val code: Int, val body: String, val session: String?)

    private fun request(network: Network?, path: String, referer: String, form: Map<String, String>?): Response {
        val url = URL("http://$ROUTER_HOST$path")
        val conn = (network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.useCaches = false
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", "application/json, text/javascript, */*; q=0.01")
            conn.setRequestProperty("Accept-Language", "el-GR,el;q=0.9,en;q=0.8")
            conn.setRequestProperty("X-Requested-With", "XMLHttpRequest")
            conn.setRequestProperty("Referer", "http://$ROUTER_HOST$referer")
            conn.setRequestProperty("Origin", "http://$ROUTER_HOST")
            session?.let { conn.setRequestProperty("Cookie", "session_id=$it") }
            if (form != null) {
                val body = form.entries.joinToString("&") {
                    URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
                }.toByteArray(Charsets.UTF_8)
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            val stream = if (code >= 400) conn.errorStream else conn.inputStream
            val text = stream?.use { readCapped(it) }.orEmpty()
            return Response(code, text, sessionFrom(conn))
        } finally {
            conn.disconnect()
        }
    }

    /** The real session id; redirects also send a dummy "session_id=/". */
    private fun sessionFrom(conn: HttpURLConnection): String? {
        for ((name, values) in conn.headerFields) {
            if (name == null || !name.equals("Set-Cookie", ignoreCase = true)) continue
            for (value in values) {
                val id = SESSION_REGEX.find(value)?.groupValues?.get(1) ?: continue
                if (id.length > 8) return id
            }
        }
        return null
    }

    private fun readCapped(input: InputStream): String {
        val out = ByteArrayOutputStream(64 * 1024)
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (out.size() + n > MAX_BYTES) throw IOException("Router answer too large")
            out.write(buffer, 0, n)
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    /** "varid" -> "varvalue" for the plain (non-list) items of a router JSON answer. */
    private fun topLevelValues(json: String): Map<String, String> {
        val result = HashMap<String, String>()
        val root = try {
            JSONArray(json.trim())
        } catch (e: JSONException) {
            return result
        }
        for (i in 0 until root.length()) {
            val item = root.optJSONObject(i) ?: continue
            if (item.optJSONArray("varvalue") != null) continue
            result[item.optString("varid")] = item.optString("varvalue")
        }
        return result
    }

    companion object {
        /** Address of the Cosmote router; also allowed for plain http in res/xml/network_security_config.xml. */
        const val ROUTER_HOST = "192.168.1.1"
        const val USERNAME = "admin"

        private const val LOGIN_PATH = "/data/Login.json"
        private const val LOGIN_REFERER = "/html/login/index.html"
        private const val CALLS_PATH = "/data/PhoneCalls.json"
        private const val CALLS_REFERER = "/html/content/phone/phone_call_list.html"
        private const val TIMEOUT_MS = 8_000
        private const val MAX_BYTES = 2 * 1024 * 1024
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36"
        private val SESSION_REGEX = Regex("""session_id=([^;\s]*)""")
    }
}
