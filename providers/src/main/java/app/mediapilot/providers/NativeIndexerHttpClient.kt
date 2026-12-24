package app.mediapilot.providers

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import java.net.HttpURLConnection
import java.net.URL
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight shared HTTP transport for indexers. Keeps cookies per host in
 * memory, applies consistent browser-compatible headers and bounded retries.
 * It does not attempt to solve CAPTCHAs or bypass access controls.
 */
class NativeIndexerHttpClient(
    private val userAgent: String = DEFAULT_USER_AGENT,
    private val connectTimeoutMillis: Int = 7_000,
    private val readTimeoutMillis: Int = 10_000,
    private val maxRetries: Int = 1,
    private val cookieScope: String = "default",
) {
    data class Response(val statusCode: Int, val body: String, val headers: Map<String, List<String>>)

    private val cookies = ConcurrentHashMap<String, String>()

    private fun cookieKey(host: String): String = "${cookieScope.lowercase()}@${host.lowercase()}"

    init {
        require(connectTimeoutMillis in 1_000..60_000)
        require(readTimeoutMillis in 1_000..60_000)
        require(maxRetries in 0..3)
        require(cookieScope.isNotBlank()) { "cookieScope must not be blank" }
    }

    suspend fun get(url: String, headers: Map<String, String> = emptyMap()): Response =
        request("GET", url, null, headers)

    suspend fun postJson(url: String, body: String, headers: Map<String, String> = emptyMap()): Response =
        request("POST", url, body, headers + ("Content-Type" to "application/json; charset=utf-8"))

    suspend fun getBody(url: String, headers: Map<String, String> = emptyMap()): String {
        val response = get(url, headers)
        check(response.statusCode in 200..299) { "HTTP ${response.statusCode} from ${URL(url).host}" }
        return response.body
    }

    suspend fun postJsonBody(url: String, body: String, headers: Map<String, String> = emptyMap()): String {
        val response = postJson(url, body, headers)
        check(response.statusCode in 200..299) { "HTTP ${response.statusCode} from ${URL(url).host}" }
        return response.body
    }

    suspend fun clearCookies(host: String? = null) {
        if (host == null) cookies.clear() else cookies.remove(cookieKey(host))
    }

    private suspend fun request(
        method: String,
        address: String,
        payload: String?,
        headers: Map<String, String>,
    ): Response = withContext(Dispatchers.IO) {
        val parsed = URL(address)
        require(parsed.protocol == "https") { "Indexer requests must use HTTPS" }
        var attempt = 0
        while (true) {
            val connection = parsed.openConnection() as HttpURLConnection
            try {
                connection.requestMethod = method
                connection.connectTimeout = connectTimeoutMillis
                connection.readTimeout = readTimeoutMillis
                connection.instanceFollowRedirects = true
                connection.setRequestProperty("User-Agent", userAgent)
                connection.setRequestProperty("Accept", "text/html,application/json,application/xml;q=0.9,*/*;q=0.8")
                connection.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                cookies[cookieKey(parsed.host)]?.let { connection.setRequestProperty("Cookie", it) }
                headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
                if (payload != null) {
                    connection.doOutput = true
                    connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                }
                val code = connection.responseCode
                connection.headerFields["Set-Cookie"]?.takeIf { it.isNotEmpty() }?.let { values ->
                    val host = cookieKey(parsed.host)
                    val updated = cookies[host].orEmpty()
                        .split(";").map(String::trim).filter { it.contains("=") }
                        .associate { it.substringBefore("=") to it }
                        .toMutableMap()
                    values.map { it.substringBefore(";").trim() }
                        .filter { it.contains("=") }
                        .forEach { cookie -> updated[cookie.substringBefore("=")] = cookie }
                    if (updated.isNotEmpty()) cookies[host] = updated.values.joinToString("; ")
                }
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val result = Response(code, body, connection.headerFields.filterKeys { it != null })
                if (!shouldRetry(method, code, attempt, maxRetries)) return@withContext result
                val retryAfter = connection.getHeaderField("Retry-After")?.toLongOrNull()?.coerceIn(0, 2)
                delay((retryAfter ?: (attempt + 1).toLong()) * 500L)
                attempt++
            } catch (io: IOException) {
                connection.disconnect()
                if (!shouldRetry(method, null, attempt, maxRetries)) throw io
                delay((attempt + 1L) * 500L)
                attempt++
            } finally {
                connection.disconnect()
            }
        }
        @Suppress("UNREACHABLE_CODE")
        error("unreachable")
    }

    companion object {
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36 MediaPilot"
        private val RETRYABLE_CODES = setOf(429, 500, 502, 503, 504)

        internal fun shouldRetry(method: String, statusCode: Int?, attempt: Int, maxRetries: Int): Boolean =
            method == "GET" && attempt < maxRetries &&
                (statusCode == null || statusCode in RETRYABLE_CODES)
    }
}
