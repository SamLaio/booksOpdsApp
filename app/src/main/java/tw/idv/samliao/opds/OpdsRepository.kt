package tw.idv.samliao.opds

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

fun sameOrigin(rootUrl: String, targetUrl: String): Boolean {
    val root = rootUrl.toHttpUrlOrNull() ?: return false
    val target = targetUrl.toHttpUrlOrNull() ?: return false
    return root.scheme == target.scheme && root.host == target.host && root.port == target.port
}

internal class FeedException(message: String) : Exception(message)

class OpdsRepository(
    private val client: OkHttpClient = OkHttpClient(),
    private val parser: OpdsParser = OpdsParser()
) {
    suspend fun fetchText(url: String, rootUrl: String, username: String, password: String): String = withContext(Dispatchers.IO) {
        val target = url.toHttpUrlOrNull() ?: throw FeedException("無效的 OPDS 網址")
        val requestBuilder = Request.Builder().url(target)
        if (username.isNotBlank() && sameOrigin(rootUrl, url)) {
            requestBuilder.header("Authorization", Credentials.basic(username, password))
        }
        val request = requestBuilder.build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                if (response.code == 401) {
                    throw FeedException("認證失敗（401），請檢查帳號密碼")
                }
                throw FeedException("HTTP ${response.code}")
            }
            response.body?.string() ?: throw FeedException("伺服器未回傳內容")
        }
    }

    suspend fun loadFeed(
        url: String,
        rootUrl: String,
        username: String,
        password: String
    ): OpdsFeed = withContext(Dispatchers.IO) {
        val body = fetchText(url, rootUrl, username, password)
        val head = body.trimStart().take(200).lowercase()
        if (head.startsWith("<!doctype html") || head.startsWith("<html")) {
            throw FeedException("回傳的是 HTML 頁面，請輸入 OPDS Feed 連結（不是網站首頁）")
        }
        parser.parse(body)
    }
}
