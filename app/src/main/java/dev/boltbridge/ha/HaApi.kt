package dev.boltbridge.ha

import dev.boltbridge.core.Units
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

class HttpReply(val code: Int, val body: String)

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

object Http {
    fun request(method: String, url: String, body: String? = null, type: String = "application/json", token: String? = null): HttpReply {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            // A redirect could carry the upload address somewhere else.
            c.instanceFollowRedirects = false
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", type)
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            return HttpReply(code, text)
        } finally {
            c.disconnect()
        }
    }
}

/** What the app keeps after signing in. The webhook can only do what a phone app can: update its own sensors, send events and call actions. */
data class Registration(val baseUrl: String, val webhookId: String, val units: Units) {
    val webhookUrl get() = "$baseUrl/api/webhook/$webhookId"
}

/** Signing in through Home Assistant's own login page, then registering as a device. */
class SignIn(address: String, allowHttp: Boolean) {
    val baseUrl: String
    val state = java.util.UUID.randomUUID().toString()
    private val clientId get() = "$baseUrl/"
    private val callback get() = "$baseUrl/?bolt_bridge=1"

    init {
        val text = address.trim().let { if ("://" in it) it else "https://$it" }
        val u = runCatching { URI(text) }.getOrNull()
        require(u?.host != null) { "That doesn't look like a web address" }
        require(u!!.scheme == "https" || (allowHttp && u.scheme == "http")) { "The address has to start with https://" }
        baseUrl = u.scheme + "://" + u.host + if (u.port > 0) ":${u.port}" else ""
    }

    val loginUrl get() = "$baseUrl/auth/authorize?response_type=code&client_id=${enc(clientId)}&redirect_uri=${enc(callback)}&state=$state"

    /** Null if this isn't the page Home Assistant sends us to when sign-in is done. */
    fun codeFrom(url: String): String? {
        if (!url.startsWith("$baseUrl/?")) return null
        val q = url.substringAfter('?').substringBefore('#').split('&').associate {
            it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
        }
        return q["code"].takeIf { q["bolt_bridge"] == "1" && q["state"] == state }
    }

    /** Swaps the one-time code for a registration, then throws the login away. */
    fun finish(code: String, deviceId: String, carName: String, appVersion: String): Registration {
        val t = Http.request("POST", "$baseUrl/auth/token",
            "grant_type=authorization_code&code=${enc(code)}&client_id=${enc(clientId)}", "application/x-www-form-urlencoded")
        if (t.code != 200) throw IOException("Home Assistant refused the sign-in (${t.code})")
        val tokens = JSONObject(t.body)
        val access = tokens.getString("access_token")
        try {
            val cfg = Http.request("GET", "$baseUrl/api/config", token = access)
            if (cfg.code != 200) throw IOException("couldn't read Home Assistant's settings (${cfg.code})")
            val us = JSONObject(cfg.body).getJSONObject("unit_system")
            val reg = Http.request("POST", "$baseUrl/api/mobile_app/registrations", JSONObject(mapOf(
                "device_id" to deviceId, "app_id" to "dev.boltbridge", "app_name" to "Bolt Bridge",
                "app_version" to appVersion, "device_name" to carName, "manufacturer" to "Chevrolet",
                "model" to "Bolt EV", "os_name" to "Bolt Bridge", "os_version" to appVersion,
                "supports_encryption" to false,
            )).toString(), token = access)
            if (reg.code != 201) throw IOException("Home Assistant didn't accept the app (${reg.code})")
            return Registration(baseUrl, JSONObject(reg.body).getString("webhook_id"),
                Units(us.optString("temperature") == "°F", us.optString("length") == "mi"))
        } finally {
            runCatching {
                Http.request("POST", "$baseUrl/auth/revoke", "token=${enc(tokens.getString("refresh_token"))}", "application/x-www-form-urlencoded")
            }
        }
    }
}

fun parseObject(text: String): JSONObject? = runCatching { JSONTokener(text).nextValue() as? JSONObject }.getOrNull()

/** Connection errors name the server and its IP address, which don't belong in a log people post publicly. */
fun hideAddresses(text: String, baseUrl: String?): String {
    val host = baseUrl?.let { runCatching { URI(it).host }.getOrNull() }
    return (if (host.isNullOrEmpty()) text else text.replace(host, "(your Home Assistant)", ignoreCase = true))
        .replace(Regex("""/[0-9a-fA-F:.%\w]+ (?=\(port)"""), "/(address) ")
        .replace(Regex("""\b\d{1,3}(\.\d{1,3}){3}\b"""), "(address)")
}
