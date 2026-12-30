package io.github.ta3hrj.elm.core

/** Version names such as "0.9.19" or "1.0", compared number by number. */
object Versions {
    fun parse(name: String): List<Int>? {
        val parts = name.trim().removePrefix("v").substringBefore('-').split('.')
        if (parts.isEmpty() || parts.size > 4) return null
        return parts.map { it.toIntOrNull() ?: return null }
    }

    /** True when [candidate] is newer than [current] ("1.0" is newer than "0.9.19"; "1.0" equals "1.0.0"). */
    fun isNewer(candidate: String, current: String): Boolean {
        val a = parse(candidate) ?: return false
        val b = parse(current) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
