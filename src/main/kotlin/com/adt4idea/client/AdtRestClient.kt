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
 */
class AdtRestClient(private val dest: AdtDestination) {

    private val base: String = dest.url.trimEnd('/') + "/sap/bc/adt"

    private val http: HttpClient = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .authenticator(null)
        .build()

    private fun authHeader(): String {
        val pwd = com.adt4idea.config.AdtSettings.getPassword(dest.name)
        val creds = "${dest.user}:$pwd"
        return "Basic " + Base64.getEncoder().encodeToString(creds.toByteArray())
    }

    private fun sapClientParam(): String =
        if (dest.client.isBlank()) "" else "?sap-client=${dest.client}"

    fun get(path: String): String {
        val req = HttpRequest.newBuilder()
            .uri(URI.create(base + path + sapClientParam()))
            .header("Authorization", authHeader())
            .header("Accept", "application/*")
            .GET()
            .build()
        val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
        if (resp.statusCode() !in 200..299) {
            throw AdtException("GET $path failed: HTTP ${resp.statusCode()} — ${resp.body().take(300)}")
        }
        return resp.body()
    }

    // ---- Phase 1 endpoints ----

    /** Capability discovery: GET /sap/bc/adt/discovery (Atom XML). */
    fun discovery(): String = get("/discovery")

    /** Repository object tree of a package: GET /sap/bc/adt/repository/nodestructure */
    fun packageNodes(packageName: String = "\$TMP"): String =
        get("/repository/nodestructure?parent_id=DEVC/K%2F%24TMP")

    /** Fetch source of an object, e.g. /oo/classes/ZCL_FOO/source/main */
    fun source(objectPath: String): String = get(objectPath)

    class AdtException(msg: String) : RuntimeException(msg)
}
