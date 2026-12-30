package io.github.ta3hrj.elm.core

/**
 * Hides logins in text that leaves the TV: error reports people send on. IPTV addresses carry the user
 * name and password in the address itself (`.../live/USER/PASS/123.ts`, `...get.php?username=U&password=P`),
 * and an exception message may quote such an address.
 */
object Redact {
    private val query = Regex("""(?i)\b(username|user|password|passwd|pwd|pass|token|auth|api[_-]?key|secret)=([^&\s"'<>]+)""")
    // Any scheme: IP cameras use rtsp://user:pass@host, some lists rtmp:// or udp:// with a login.
    private val userInfo = Regex("""(?i)\b([a-z][a-z0-9+.-]*://)[^/\s:@"'<>]+:[^/\s@"'<>]+@""")
    private val xtreamPath = Regex("""(?i)/(live|movie|series|timeshift)/[^/\s"'<>]+/[^/\s"'<>]+/""")
    // The short Xtream form without "live": http://host:port/USER/PASS/123 (also 123.ts, 123.m3u8).
    private val shortPath = Regex("""(?i)\b(https?://[^/\s"'<>]+)/[^/\s"'<>?]+/[^/\s"'<>?]+/(\d+(?:\.\w+)?)(?=$|[^\w/.-]|\.(?:\s|$))""")
    private val bearer = Regex("""(?i)\b(bearer|basic)\s+[A-Za-z0-9._~+/=-]{8,}""")

    fun text(input: String): String = input
        .replace(userInfo) { "${it.groupValues[1]}***:***@" }
        .replace(xtreamPath) { "/${it.groupValues[1]}/***/***/" }
        .replace(shortPath) { "${it.groupValues[1]}/***/***/${it.groupValues[2]}" }
        .replace(query) { "${it.groupValues[1]}=***" }
        .replace(bearer) { "${it.groupValues[1]} ***" }
}
