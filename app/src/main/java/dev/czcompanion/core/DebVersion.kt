package dev.czcompanion.core

/** Debian version ordering (Debian Policy 5.6.12). */
object DebVersion : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        val (ea, ua, ra) = split(a)
        val (eb, ub, rb) = split(b)
        if (ea != eb) return ea.compareTo(eb)
        val upstream = part(ua, ub)
        return if (upstream != 0) upstream else part(ra, rb)
    }

    private fun split(v: String): Triple<Long, String, String> {
        val colon = v.indexOf(':')
        val epoch = if (colon > 0) v.substring(0, colon).toLongOrNull() ?: 0 else 0
        val rest = if (colon >= 0) v.substring(colon + 1) else v
        val dash = rest.lastIndexOf('-')
        return if (dash >= 0) Triple(epoch, rest.substring(0, dash), rest.substring(dash + 1)) else Triple(epoch, rest, "")
    }

    private fun order(c: Char?): Int = when {
        c == null || c.isDigit() -> 0
        c == '~' -> -1
        c.isLetter() -> c.code
        else -> c.code + 256
    }

    private fun part(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length || j < b.length) {
            while ((i < a.length && !a[i].isDigit()) || (j < b.length && !b[j].isDigit())) {
                val x = order(a.getOrNull(i))
                val y = order(b.getOrNull(j))
                if (x != y) return x.compareTo(y)
                i++
                j++
            }
            var si = i
            while (i < a.length && a[i].isDigit()) i++
            var sj = j
            while (j < b.length && b[j].isDigit()) j++
            while (si < i && a[si] == '0') si++
            while (sj < j && b[sj] == '0') sj++
            if (i - si != j - sj) return (i - si).compareTo(j - sj)
            val cmp = a.substring(si, i).compareTo(b.substring(sj, j))
            if (cmp != 0) return cmp.coerceIn(-1, 1)
        }
        return 0
    }
}
