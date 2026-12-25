package tw.idv.samliao.opds

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException

data class OpdsUiState(
    val profileName: String = "",
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val activeUrl: String = "",
    val activeUsername: String = "",
    val activePassword: String = "",
    val activeProfileName: String = "",
    val pageId: Long = 0,
    val loading: Boolean = false,
    val feedTitle: String = "",
    val books: List<OpdsBook> = emptyList(),
    val error: String? = null,
    val canGoBack: Boolean = false,
    val canGoNextPage: Boolean = false,
    val canGoPreviousPage: Boolean = false,
    val canSearch: Boolean = false,
    val contextLabel: String = "",
    val debugUrlMessage: String? = null
)

class OpdsViewModel(
    private val repository: OpdsRepository = OpdsRepository(),
    private val navigator: OpdsNavigator = OpdsNavigator()
) : ViewModel() {
    companion object {
        private const val DEBUG_POPUP_ENABLED = false
    }
    data class BookActionLink(
        val label: String,
        val url: String,
        val extensionHint: String = "",
        val mimeType: String = ""
    )

    private val _uiState = MutableStateFlow(OpdsUiState())
    val uiState: StateFlow<OpdsUiState> = _uiState.asStateFlow()
    private data class HistoryEntry(val url: String, val contextLabel: String)
    private val urlHistory = ArrayDeque<HistoryEntry>()
    private enum class Navigation { ROOT, PUSH, BACK, PAGE }

    fun updateUrl(newUrl: String) {
        _uiState.value = _uiState.value.copy(url = newUrl)
    }

    fun updateProfileName(newName: String) {
        _uiState.value = _uiState.value.copy(profileName = newName)
    }

    fun updateUsername(newUsername: String) {
        _uiState.value = _uiState.value.copy(username = newUsername)
    }

    fun updatePassword(newPassword: String) {
        _uiState.value = _uiState.value.copy(password = newPassword)
    }

    fun loadFeed() {
        val targetUrl = _uiState.value.url.trim()
        navigate(Navigation.ROOT, "", "讀取 Feed") {
            targetUrl.ifBlank { throw FeedException("請輸入 OPDS URL") }
        }
    }

    fun showDebugMessage(message: String) {
        if (DEBUG_POPUP_ENABLED) {
            _uiState.value = _uiState.value.copy(debugUrlMessage = message)
        }
    }

    fun clearDebugUrlMessage() {
        _uiState.value = _uiState.value.copy(debugUrlMessage = null)
    }

    fun isDebugPopupEnabled(): Boolean = DEBUG_POPUP_ENABLED

    fun openBook(book: OpdsBook) {
        val navLink = navigator.pickNavigationLink(book) ?: return
        navigate(Navigation.PUSH, book.title, "開啟子節點：${book.title}") {
            navigator.resolveFromCurrent(navLink.href).ifBlank { throw FeedException("無法解析子節點 URL") }
        }
    }

    fun goBack() {
        val previous = urlHistory.lastOrNull() ?: return
        navigate(Navigation.BACK, previous.contextLabel, "返回上一層") { previous.url }
    }

    fun goNextPage() {
        val next = navigator.resolveFeedLinkUrl("next") ?: return
        navigate(Navigation.PAGE, _uiState.value.contextLabel, "前往下一頁") { next }
    }

    fun goPreviousPage() {
        val prev = navigator.resolveFeedLinkUrl("previous") ?: navigator.resolveFeedLinkUrl("prev") ?: return
        navigate(Navigation.PAGE, _uiState.value.contextLabel, "前往上一頁") { prev }
    }

    fun searchInOpds(query: String) {
        val trimmed = query.trim()
        val state = _uiState.value
        navigate(Navigation.PUSH, "搜尋: $trimmed", "搜尋：$trimmed") {
            if (trimmed.isBlank()) throw FeedException("請輸入搜尋關鍵字")
            navigator.resolveSearchUrl(trimmed) { url ->
                repository.fetchText(url, state.activeUrl, state.activeUsername, state.activePassword)
            } ?: throw FeedException("此 OPDS 不支援搜尋")
        }
    }

    fun dismissError() {
        _uiState.value = _uiState.value.copy(error = null)
    }

    private fun navigate(
        navigation: Navigation,
        contextLabel: String,
        reason: String,
        resolveUrl: suspend () -> String
    ) {
        val state = _uiState.value
        if (state.loading) return
        _uiState.value = state.copy(loading = true, error = null)
        viewModelScope.launch {
            try {
                val targetUrl = resolveUrl()
                val isRoot = navigation == Navigation.ROOT
                val rootUrl = if (isRoot) targetUrl else state.activeUrl
                val username = if (isRoot) state.username else state.activeUsername
                val password = if (isRoot) state.password else state.activePassword
                showUrlChangeDebug(reason, targetUrl)
                val feed = repository.loadFeed(targetUrl, rootUrl, username, password)
                when (navigation) {
                    Navigation.ROOT -> urlHistory.clear()
                    Navigation.PUSH -> urlHistory.addLast(HistoryEntry(navigator.currentFeedUrl, state.contextLabel))
                    Navigation.BACK -> urlHistory.removeLast()
                    Navigation.PAGE -> Unit
                }
                navigator.updateFeedContext(targetUrl, feed.links)
                val latest = _uiState.value
                _uiState.value = latest.copy(
                    url = if (isRoot && latest.url == state.url) targetUrl else latest.url,
                    activeUrl = rootUrl,
                    activeUsername = username,
                    activePassword = password,
                    activeProfileName = if (isRoot) {
                        state.profileName.ifBlank { feed.title.ifBlank { rootUrl } }
                    } else state.activeProfileName,
                    pageId = state.pageId + 1,
                    loading = false,
                    feedTitle = feed.title,
                    books = feed.books,
                    error = null,
                    canGoBack = urlHistory.isNotEmpty(),
                    canGoNextPage = navigator.hasFeedRel("next"),
                    canGoPreviousPage = navigator.hasFeedRel("previous") || navigator.hasFeedRel("prev"),
                    canSearch = navigator.hasFeedSearch(),
                    contextLabel = contextLabel
                )
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                val message = when (ex) {
                    is FeedException -> ex.message
                    is IOException -> "無法連接，請確認連線狀況"
                    else -> "讀取失敗，請確認 OPDS 內容"
                }
                _uiState.value = _uiState.value.copy(loading = false, error = message)
            }
        }
    }

    fun hasNavigableLink(book: OpdsBook): Boolean = navigator.pickNavigationLink(book) != null
    fun hasReadableLink(book: OpdsBook): Boolean = navigator.pickReadableLinks(book).isNotEmpty()
    fun resolveReadableLinks(book: OpdsBook): List<BookActionLink> {
        return navigator.pickReadableLinks(book).mapNotNull { link ->
            val url = navigator.resolveFromCurrent(link.href).ifBlank { return@mapNotNull null }
            val extensionHint = bestExtensionHint(link.type, url)
            val label = when {
                extensionHint.isNotBlank() -> "下載 ${extensionHint.uppercase()}"
                link.rel.contains("acquisition", ignoreCase = true) -> "下載書籍"
                else -> "開啟連結"
            }
            BookActionLink(label = label, url = url, extensionHint = extensionHint, mimeType = link.type)
        }
    }

    fun buildDownloadDebugMessage(action: BookActionLink): String {
        val regexGet = """/get/([a-z0-9]+)(/|\?|$)"""
        val regexDownload = """/download/\d+/([a-z0-9]+)(/|\?|$)"""
        val lowerUrl = action.url.lowercase()
        val urlExt = Regex(regexGet).find(lowerUrl)?.groupValues?.getOrNull(1)
            ?: Regex(regexDownload).find(lowerUrl)?.groupValues?.getOrNull(1)
            ?: ""
        val mimeExt = mimeToExtension(action.mimeType)
        return buildString {
            appendLine("下載 URL：${action.url}")
            appendLine("目前 regex(get)：$regexGet")
            appendLine("目前 regex(download)：$regexDownload")
            appendLine("URL 解析結果：${if (urlExt.isBlank()) "(未命中)" else urlExt}")
            appendLine("MIME：${action.mimeType.ifBlank { "(空)" }}")
            appendLine("MIME 解析結果：${if (mimeExt.isBlank()) "(空)" else mimeExt}")
            append("最終 extensionHint：${if (action.extensionHint.isBlank()) "(空)" else action.extensionHint}")
        }
    }

    private fun showUrlChangeDebug(reason: String, targetUrl: String) {
        if (!DEBUG_POPUP_ENABLED) return
        val current = navigator.currentFeedUrl.ifBlank { "(空)" }
        val next = targetUrl.ifBlank { "(空)" }
        showDebugMessage(
            buildString {
                appendLine("URL 即將變更")
                appendLine("動作：$reason")
                appendLine("目前 URL：$current")
                append("目標 URL：$next")
            }
        )
    }

    private fun bestExtensionHint(type: String, url: String): String {
        val fromUrl = urlToExtension(url)
        if (fromUrl.isNotBlank()) return fromUrl
        return mimeToExtension(type)
    }

    private fun mimeToExtension(type: String): String {
        val normalized = type.lowercase().substringBefore(";").trim()
        return when (normalized) {
            "application/epub+zip" -> "epub"
            "application/pdf" -> "pdf"
            "application/x-mobipocket-ebook" -> "mobi"
            "application/x-mobi8-ebook" -> "azw3"
            "application/vnd.amazon.ebook" -> "azw"
            "application/x-cbz", "application/vnd.comicbook+zip" -> "cbz"
            "application/x-cbr", "application/vnd.comicbook-rar" -> "cbr"
            "application/zip" -> "zip"
            "application/x-rar-compressed" -> "rar"
            "text/plain" -> "txt"
            "text/markdown" -> "md"
            else -> {
                val subtype = normalized.substringAfter("/", "").substringBefore("+").ifBlank { "" }
                when (subtype) {
                    "x-mobi8-ebook" -> "azw3"
                    "x-mobipocket-ebook" -> "mobi"
                    else -> ""
                }
            }
        }
    }

    private fun urlToExtension(url: String): String {
        val lower = url.lowercase()
        val known = listOf("epub", "pdf", "mobi", "azw3", "azw", "fb2", "txt", "rtf", "docx", "cbz", "cbr", "zip", "rar")
        val getMatch = Regex("/get/([a-z0-9]+)(/|\\?|$)").find(lower)?.groupValues?.getOrNull(1).orEmpty()
        if (getMatch in known) return getMatch

        val downloadMatch = Regex("/download/\\d+/([a-z0-9]+)(/|\\?|$)").find(lower)?.groupValues?.getOrNull(1).orEmpty()
        if (downloadMatch in known) return downloadMatch

        val formatMatch = Regex("[?&](format|type)=([a-z0-9]+)(&|$)").find(lower)?.groupValues?.getOrNull(2).orEmpty()
        if (formatMatch in known) return formatMatch

        val pathExt = lower.substringBefore('?').substringAfterLast('.', "")
        return if (pathExt in known) pathExt else ""
    }

    fun resolveCoverUrl(book: OpdsBook): String? {
        val coverLink = navigator.pickCoverLink(book) ?: return null
        return navigator.resolveFromCurrent(coverLink.href).ifBlank { null }
    }
}
