package tw.idv.samliao.opds

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil.request.CachePolicy
import coil.request.ImageRequest
import okhttp3.Credentials

@Composable
fun rememberCoverRequest(
    url: String?,
    feedUrl: String,
    username: String,
    password: String
): ImageRequest? {
    val context = LocalContext.current
    return remember(context, url, feedUrl, username, password) {
        url?.let {
            ImageRequest.Builder(context)
                .data(it)
                .apply {
                    if (username.isNotBlank() && sameOrigin(feedUrl, it)) {
                        addHeader("Authorization", Credentials.basic(username, password))
                        memoryCachePolicy(CachePolicy.DISABLED)
                        diskCachePolicy(CachePolicy.DISABLED)
                    }
                }
                .build()
        }
    }
}
