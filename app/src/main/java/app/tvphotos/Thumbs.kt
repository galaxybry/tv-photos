package app.tvphotos

import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.LazyHeaders

/** Picker media URLs need the OAuth access token in the Authorization header. */
fun authedUrl(url: String, token: String) =
    GlideUrl(url, LazyHeaders.Builder().addHeader("Authorization", "Bearer $token").build())
