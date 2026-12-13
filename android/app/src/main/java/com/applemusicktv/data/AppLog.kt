package com.applemusicktv.data

/**
 * App-wide event log. Any class can call [log] WITHOUT injecting the web server — it always writes
 * to logcat (tag "AMLOG") and, when the phone web server is up, forwards to its live stream so the
 * line shows on :8080 / :8081 / the bug report alongside playback + network logs.
 *
 * InAppWebServer registers [sink] on start; before that (or with the server off) lines still hit
 * logcat. Keep messages short and value-free for anything sensitive (never log tokens/credentials).
 */
object AppLog {
    /** Set by InAppWebServer -> addLog(level, msg). Null when the server isn't running. */
    @Volatile
    var sink: ((String, String) -> Unit)? = null

    fun log(tag: String, msg: String) {
        android.util.Log.i("AMLOG", "[$tag] $msg")
        runCatching { sink?.invoke(tag, msg) }
    }
}
