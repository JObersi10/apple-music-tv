package com.applemusicktv.hiro

/** Base structured error mirroring hiro.errors.HiroError (stage + detail map). */
open class HiroError(
    message: String,
    val detail: Map<String, Any?> = emptyMap(),
    cause: Throwable? = null,
) : Exception(message, cause) {
    open val stage: String = "unknown"
    override fun toString(): String {
        val base = super.message ?: ""
        if (detail.isEmpty()) return "[$stage] $base"
        val extra = detail.entries.joinToString(" ") { "${it.key}=${it.value}" }
        return "[$stage] $base ($extra)"
    }
}

class ConfigError(message: String, detail: Map<String, Any?> = emptyMap()) :
    HiroError(message, detail) {
    override val stage: String = "config"
}

class IdentityError(message: String, detail: Map<String, Any?> = emptyMap()) :
    HiroError(message, detail) {
    override val stage: String = "identity"
}

class PlaylistError(message: String, detail: Map<String, Any?> = emptyMap()) :
    HiroError(message, detail) {
    override val stage: String = "playlist"
}

class MediaError(message: String, detail: Map<String, Any?> = emptyMap()) :
    HiroError(message, detail) {
    override val stage: String = "media"
}
