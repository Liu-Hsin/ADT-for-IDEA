package com.adt4idea.client

import com.adt4idea.config.AdtDestination
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64

/**
 * Minimal ADT REST client (Phase 1).
 * Protocol reference: github.com/larshp/abap-adt-api (Apache-2.0), reimplemented in Kotlin.
 *
 * ADT protocol notes:
 * - GET  : plain read
 * - POST/PUT/DELETE: must carry header "x-csrf-token" obtained via
 *   GET /sap/bc/adt/csrf with request header "x-csrf-token: fetch".
 */
class AdtRestClient(private val dest: AdtDestination, private val pwdOverride: String? = null) {

    private val base: String = run {
        var u = dest.url.trim()
        if (!u.contains("://")) u = "https://$u"   // tolerate scheme-less input
        if (u.endsWith("/")) u = u.trimEnd('/')
        u + "/sap/bc/adt"
    }

    private val http: HttpClient = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .cookieHandler(java.net.CookieManager())   // keep SAP session cookies across calls
        .build()

    @Volatile
    private var csrfToken: String? = null

    private fun authHeader(): String {
        val pwd = pwdOverride ?: com.adt4idea.config.AdtSettings.getPassword(dest.name)
        val creds = "${dest.user}:$pwd"
        return "Basic " + Base64.getEncoder().encodeToString(creds.toByteArray())
    }

    private fun sapClientParam(): String =
        if (dest.client.isBlank()) "" else "?sap-client=${dest.client}"

    private fun newBuilder(): HttpRequest.Builder =
        HttpRequest.newBuilder()
            .header("Authorization", authHeader())
            .header("Accept", "application/*")

    /**
     * Fetch CSRF token with "x-csrf-token: fetch" header.
     * Preferred endpoint: GET /sap/bc/adt (root resource). Fallback:
     * GET /sap/bc/adt/compatibility/graph (abap-adt-api's choice) for
     * systems where the root doesn't respond to the fetch header.
     */
    @Synchronized
    private fun fetchCsrfToken(): String {
        csrfToken?.let { return it }
        val attempts = mutableListOf<String>()
        for (endpoint in listOf("/", "/compatibility/graph")) {
            val req = newBuilder()
                .uri(URI.create(base + endpoint + sapClientParam()))
                .header("x-csrf-token", "fetch")
                .GET()
                .build()
            try {
                val resp = sendWithRetry(req)
                val token = resp.headers().firstValue("x-csrf-token").orElse(null)
                if (resp.statusCode() in 200..299 && !token.isNullOrBlank() && token != "fetch") {
                    csrfToken = token
                    return token
                }
                attempts.add("$endpoint → HTTP ${resp.statusCode()}, token=${token ?: "<absent>"}")
            } catch (e: java.io.IOException) {
                attempts.add("$endpoint → IO error: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        throw AdtException("Could not fetch CSRF token. Attempts: " + attempts.joinToString("; "))
    }

    /** Send with retry on transient network errors (TLS handshake reset, connection reset). */
    private fun sendWithRetry(req: HttpRequest, attempts: Int = 3): HttpResponse<String> {
        var last: Exception? = null
        for (i in 1..attempts) {
            try {
                return http.send(req, HttpResponse.BodyHandlers.ofString())
            } catch (e: java.io.IOException) {
                last = e
                if (e !is java.net.SocketException &&
                    e !is javax.net.ssl.SSLException &&
                    e !is java.net.http.HttpTimeoutException
                ) throw e   // non-transient — rethrow immediately
                Thread.sleep(300L * i)   // brief backoff
            }
        }
        throw last ?: IllegalStateException("unreachable")
    }

    fun get(path: String): String {
        val req = newBuilder()
            .uri(URI.create(base + path + sapClientParam()))
            .GET()
            .build()
        val resp = sendWithRetry(req)
        if (resp.statusCode() !in 200..299) {
            throw AdtException("GET $path failed: HTTP ${resp.statusCode()} — ${resp.body().take(300)}")
        }
        return resp.body()
    }

    /** POST with automatic CSRF token (re-fetches once on 403 in case the session expired). */
    fun post(path: String, query: String): String {
        for (attempt in 1..2) {
            val req = newBuilder()
                .uri(URI.create(base + path + "?$query" + sapClientParam().replaceFirst("?", "&")))
                .header("x-csrf-token", fetchCsrfToken())
                .POST(HttpRequest.BodyPublishers.noBody())
                .build()
            val resp = sendWithRetry(req)
            if (resp.statusCode() in 200..299) return resp.body()
            if (resp.statusCode() == 403 && attempt == 1) { csrfToken = null; continue }   // token stale — refetch
            throw AdtException("POST $path failed: HTTP ${resp.statusCode()} — ${resp.body().take(300)}")
        }
        throw AdtException("POST $path failed after CSRF retry")
    }

    // ---- Phase 1 endpoints ----

    /** Capability discovery: GET /sap/bc/adt/discovery (Atom XML). */
    fun discovery(): String = get("/discovery")

    /** Package node tree: POST /sap/bc/adt/repository/nodestructure (POST required, GET → 405). */
    fun packageNodes(packageName: String = "\$TMP", parentType: String = "DEVC/K"): String =
        post("/repository/nodestructure",
            "parent_type=" + java.net.URLEncoder.encode(parentType, "UTF-8") +
                    "&parent_name=" + java.net.URLEncoder.encode(packageName, "UTF-8") +
                    "&parent_tech_name=" + java.net.URLEncoder.encode(packageName, "UTF-8") +
                    "&withShortDescriptions=true")

    /** Fetch source of an object, e.g. /oo/classes/ZCL_FOO/source/main */
    fun source(objectPath: String): String = get(objectPath)

    class AdtException(msg: String) : RuntimeException(msg)
}
