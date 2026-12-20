package com.applemusicktv.hiro

// Generated from hiro/errors.py SERVICE_ERROR_HINTS.
internal object ErrorHints {
    internal val SERVICE_ERROR_HINTS = mapOf(
        "-22947" to ("Two-factor authentication (2FA) code required" to "Check your trusted device for the 6-digit code and supply it via --two-factor file:<path> or interactive prompt; if an enrolled device triggered 2FA unexpectedly, verify that the store profile uses a full 111-byte guid."),
        "-29004" to ("Invalid device state" to "Run `hiro device verify` to inspect the store profile under --store-state, and reprovision or import a valid profile if needed."),
        "3058" to ("Authorized device slot limit reached" to "Remove an unused device via `hiro device slots` / `hiro device unbind` to free a slot, or retry with an already-enrolled store profile."),
        "AMD-Action:subPlaybackDispatch:SM" to ("AMD device/OTP verification rejected on subPlaybackDispatch" to "Check system clock synchronization (or stale CDN clock skew), run `hiro device verify` to inspect the store profile, or re-run `hiro login`."),
        "5113" to ("FairPlay subscription keybag/sbsync refresh refused" to "Verify that the store profile User-Agent carries (dt:66) matching sbsync/device state and that the account has an active subscription, then re-run `hiro login` to refresh the session."),
        "3077" to ("Playback asset unavailable for this account or storefront" to "Verify storefront availability for this track, or retry with `--source enhanced-hls`."),
        "3046" to ("Item playback not permitted in the current storefront or region" to "Verify that your account storefront matches the track region."),
        "3006" to ("Account authorization refused for playback" to "Re-run `hiro login` to refresh account credentials and verify subscription eligibility.")
    )
    fun serviceErrorHint(vararg codes: Any?): String {
        for (raw in codes) {
            if (raw == null || raw is Boolean) continue
            val key = raw.toString().trim()
            SERVICE_ERROR_HINTS[key]?.let { (summary, guidance) -> return "[$key] $summary. Next: $guidance" }
        }
        return ""
    }
}
