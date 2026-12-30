package dev.czcompanion.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Runs [attempt] after each pause in [waits] until it succeeds. Returns null once they are used up,
 * or as soon as an error is [hopeless].
 */
suspend fun <T : Any> retrying(waits: List<Long>, hopeless: (Exception) -> Boolean = { false }, attempt: suspend () -> T): T? {
    for (wait in waits) {
        delay(wait)
        try {
            return attempt()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (hopeless(e)) break
        }
    }
    return null
}
