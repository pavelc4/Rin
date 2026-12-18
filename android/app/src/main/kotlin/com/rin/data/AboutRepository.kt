package com.rin.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private const val OWNER_LOGIN = "Pavelc4"
private const val REPO_NAME = "Rin"
private const val DEFAULT_BIO = "Rust terminal core, package manager, and Android Compose UI"

data class OwnerInfo(
    val login: String,
    val name: String,
    val bio: String,
    val htmlUrl: String,
    val avatarUrl: String?,
)

data class Contributor(
    val login: String,
    val avatarUrl: String,
    val htmlUrl: String,
    val contributions: Int,
    val role: String = "Community Contributor",
)

object AboutRepository {
    val defaultOwner = OwnerInfo(
        login = OWNER_LOGIN,
        name = "Pavelc",
        bio = DEFAULT_BIO,
        htmlUrl = "https://github.com/$OWNER_LOGIN",
        avatarUrl = "https://github.com/$OWNER_LOGIN.png",
    )

    val defaultOrg = OwnerInfo(
        login = "Xtra-Manager-Software",
        name = "Xtra Manager Software Community",
        bio = "Open source community for developers, users, and application enthusiasts.",
        htmlUrl = "https://github.com/Xtra-Manager-Software",
        avatarUrl = "https://github.com/Xtra-Manager-Software.png",
    )

    fun filterContributors(list: List<Contributor>): List<Contributor> =
        list.filter { contributor ->
            val login = contributor.login.lowercase()
            login != OWNER_LOGIN.lowercase() &&
                !login.contains("[bot]") &&
                login != "github-actions" &&
                login != "dependabot" &&
                !login.contains("actions-user")
        }

    suspend fun fetchOwner(): OwnerInfo = fetchProfile(OWNER_LOGIN, defaultOwner)

    suspend fun fetchOrg(): OwnerInfo = fetchProfile("Xtra-Manager-Software", defaultOrg)

    private suspend fun fetchProfile(login: String, fallback: OwnerInfo): OwnerInfo = withContext(Dispatchers.IO) {
        val body = fetchJson("https://api.github.com/users/$login") ?: return@withContext fallback
        runCatching {
            val obj = JSONObject(body)
            OwnerInfo(
                login = obj.optString("login").ifBlank { fallback.login },
                name = obj.optString("name").ifBlank { fallback.name },
                bio = obj.optString("bio").ifBlank { fallback.bio },
                htmlUrl = obj.optString("html_url").ifBlank { fallback.htmlUrl },
                avatarUrl = obj.optString("avatar_url").ifBlank { fallback.avatarUrl },
            )
        }.getOrDefault(fallback)
    }

    suspend fun fetchContributors(): List<Contributor> = withContext(Dispatchers.IO) {
        val body = fetchJson("https://api.github.com/repos/$OWNER_LOGIN/$REPO_NAME/contributors")
            ?: return@withContext emptyList()
        runCatching {
            val array = JSONArray(body)
            List(array.length()) { i ->
                val obj = array.getJSONObject(i)
                Contributor(
                    login = obj.optString("login"),
                    avatarUrl = obj.optString("avatar_url"),
                    htmlUrl = obj.optString("html_url"),
                    contributions = obj.optInt("contributions"),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun fetchJson(url: String): String? = runCatching {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("User-Agent", "Rin-App")
            setRequestProperty("Accept", "application/vnd.github+json")
            connectTimeout = 6_000
            readTimeout = 6_000
        }
        try {
            if (connection.responseCode == 200) {
                connection.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } finally {
            connection.disconnect()
        }
    }.getOrNull()
}
