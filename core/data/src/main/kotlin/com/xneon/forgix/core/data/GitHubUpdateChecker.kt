package com.xneon.forgix.core.data

import com.xneon.forgix.core.model.UpdateCheckResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL

/**
 * Queries GitHub Releases API ONLY when explicitly triggered by the user from Settings / About.
 */
object GitHubUpdateChecker {

    private const val RELEASES_LATEST_URL =
        "https://api.github.com/repos/XNEON-Technologies/FORGIX/releases/latest"

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun checkLatestRelease(currentVersion: String): UpdateCheckResult =
        withContext(Dispatchers.IO) {
            val connection = try {
                (URL(RELEASES_LATEST_URL).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "XNEON-FORGIX/$currentVersion")
                }
            } catch (t: Throwable) {
                return@withContext UpdateCheckResult.Error("Unable to open network connection: ${t.message}")
            }

            try {
                when (val code = connection.responseCode) {
                    HttpURLConnection.HTTP_NOT_FOUND -> {
                        UpdateCheckResult.NoReleasesPublished(currentVersion)
                    }
                    HttpURLConnection.HTTP_OK -> {
                        val body = connection.inputStream.bufferedReader().use { it.readText() }
                        val obj = json.parseToJsonElement(body).jsonObject
                        val tag = obj["tag_name"]?.jsonPrimitive?.content.orEmpty()
                        val htmlUrl = obj["html_url"]?.jsonPrimitive?.content
                            ?: "https://github.com/XNEON-Technologies/FORGIX/releases"
                        val notes = obj["body"]?.jsonPrimitive?.content?.take(300)
                        val normalizedLatest = tag.removePrefix("v").trim()
                        val normalizedCurrent = currentVersion.substringBefore("-debug").removePrefix("v").trim()
                        if (normalizedLatest.isNotEmpty() && normalizedLatest != normalizedCurrent) {
                            UpdateCheckResult.UpdateAvailable(
                                currentVersion = normalizedCurrent,
                                latestVersion = tag,
                                releaseUrl = htmlUrl,
                                notes = notes
                            )
                        } else {
                            UpdateCheckResult.UpToDate(currentVersion, tag.ifBlank { null })
                        }
                    }
                    else -> {
                        UpdateCheckResult.Error("GitHub API returned HTTP $code.")
                    }
                }
            } catch (t: Throwable) {
                UpdateCheckResult.Error("Update check failed: ${t.message ?: t::class.java.simpleName}")
            } finally {
                connection.disconnect()
            }
        }
}
