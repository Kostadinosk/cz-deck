package dev.czcompanion.core

/** Quotes one argument for POSIX sh. */
fun shq(s: String): String = "'" + s.replace("'", "'\\''") + "'"

private val PACKAGE_NAME = Regex("^[a-z0-9][a-z0-9+.-]+$")

fun isPackageName(s: String): Boolean = PACKAGE_NAME.matches(s)

fun requirePackageName(s: String): String {
    require(isPackageName(s)) { "Invalid package name: $s" }
    return s
}
