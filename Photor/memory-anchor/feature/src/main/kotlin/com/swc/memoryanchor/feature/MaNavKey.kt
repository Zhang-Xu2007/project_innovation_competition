package com.swc.memoryanchor.feature


import kotlinx.serialization.Serializable

/** §6.1 内部键集：Home / Theme / Event / Detail / Preferences。 */
sealed interface MaNavKey {
    @Serializable
    data object Home : MaNavKey

    @Serializable
    data class Theme(val anchorId: String) : MaNavKey

    @Serializable
    data class Event(val anchorId: String) : MaNavKey

    @Serializable
    data class PhotoDetail(val photoId: String, val anchorId: String?) : MaNavKey

    @Serializable
    data object Preferences : MaNavKey
}
