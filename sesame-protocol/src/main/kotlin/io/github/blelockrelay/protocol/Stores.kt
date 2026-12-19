// Copied from github.com/g150446/ble-lock-relay protocol/ at 80e5c63. Change it there and copy it here.
package io.github.blelockrelay.protocol

import java.security.SecureRandom

/** A registered controller. Public keys only: the relay never sees a controller's private key. */
data class ControllerRecord(
    /** [Crypto.idOf] of [statusKey]. */
    val id: String,
    val name: String,
    val statusKey: String,
    val unlockKey: String?,
    val pairedAtEpochMillis: Long,
    val revoked: Boolean = false,
)

/** Where the relay keeps its controllers. Implementations must be thread-safe and persist before returning. */
interface ControllerStore {
    fun find(id: String): ControllerRecord?

    fun all(): List<ControllerRecord>

    /** Adds a new controller. False if one with the same id exists (revoked or not). */
    fun add(record: ControllerRecord): Boolean

    /** Marks a controller revoked. It can never be used or paired again with the same key. */
    fun revoke(id: String): Boolean
}

class InMemoryControllerStore : ControllerStore {
    private val records = LinkedHashMap<String, ControllerRecord>()

    @Synchronized override fun find(id: String): ControllerRecord? = records[id]

    @Synchronized override fun all(): List<ControllerRecord> = records.values.toList()

    @Synchronized override fun add(record: ControllerRecord): Boolean {
        if (records.containsKey(record.id)) return false
        records[record.id] = record
        return true
    }

    @Synchronized override fun revoke(id: String): Boolean {
        val r = records[id] ?: return false
        records[id] = r.copy(revoked = true)
        return true
    }
}

/**
 * One-time challenges. Each lives [ttlMillis], is bound to one controller, and is gone after one use (even a failed
 * one). At most [perController] outstanding per controller and [total] overall: the oldest is dropped to make room.
 * Times are from a monotonic clock in milliseconds.
 */
class ChallengeStore(
    private val clock: () -> Long,
    private val random: SecureRandom = SecureRandom(),
    val ttlMillis: Long = 30_000,
    private val perController: Int = 4,
    private val total: Int = 32,
) {
    private class Entry(val controllerId: String, val issuedAt: Long)

    private val entries = LinkedHashMap<String, Entry>()

    enum class Check { VALID, MISSING, EXPIRED, WRONG_CONTROLLER }

    @Synchronized
    fun issue(controllerId: String): String {
        purge()
        val mine = entries.filterValues { it.controllerId == controllerId }.keys
        if (mine.size >= perController) entries.remove(mine.first())
        if (entries.size >= total) entries.remove(entries.keys.first())
        val challenge = B64.encode(Crypto.randomBytes(CHALLENGE_BYTES, random))
        entries[challenge] = Entry(controllerId, clock())
        return challenge
    }

    /** Removes [challenge] whatever the outcome, then says whether it was valid for [controllerId]. */
    @Synchronized
    fun consume(challenge: String, controllerId: String): Check {
        val entry = entries.remove(challenge) ?: return Check.MISSING
        return when {
            clock() - entry.issuedAt > ttlMillis -> Check.EXPIRED
            entry.controllerId != controllerId -> Check.WRONG_CONTROLLER
            else -> Check.VALID
        }
    }

    @Synchronized
    fun outstanding(): Int {
        purge()
        return entries.size
    }

    private fun purge() {
        val now = clock()
        entries.entries.removeAll { now - it.value.issuedAt > ttlMillis }
    }

    companion object {
        const val CHALLENGE_BYTES = 32
    }
}

/**
 * One pairing window, opened from the relay's screen. The secret is 32 random bytes, valid for [ttlMillis],
 * and good for exactly one successful pairing. A few failures close it.
 */
class PairingSession(
    private val clock: () -> Long,
    random: SecureRandom = SecureRandom(),
    val ttlMillis: Long = 5 * 60_000,
) {
    private val secret: ByteArray = Crypto.randomBytes(SECRET_BYTES, random)
    private val openedAt = clock()
    private var failures = 0
    private var closed = false

    enum class Check { VALID, CLOSED, EXPIRED, BAD_MAC }

    val secretB64: String get() = B64.encode(secret)

    @Synchronized
    fun isOpen(): Boolean = !closed && clock() - openedAt <= ttlMillis

    @Synchronized
    fun remainingMillis(): Long = if (closed) 0 else (ttlMillis - (clock() - openedAt)).coerceAtLeast(0)

    /** Checks the MAC over [data]. A valid MAC does not close the session: call [close] once pairing has succeeded. */
    @Synchronized
    fun check(data: ByteArray, macB64: String): Check {
        if (closed) return Check.CLOSED
        if (clock() - openedAt > ttlMillis) {
            close()
            return Check.EXPIRED
        }
        val mac = B64.decode(macB64)
        if (mac == null || !sameBytes(mac, Crypto.hmac(secret, data))) {
            if (++failures >= MAX_FAILURES) close()
            return Check.BAD_MAC
        }
        return Check.VALID
    }

    @Synchronized
    fun close() {
        closed = true
        secret.fill(0)
    }

    companion object {
        const val SECRET_BYTES = 32
        const val MAX_FAILURES = 3
    }
}

/**
 * Limits who can keep trying. A source (remote address, kept in memory only) with [maxFailures] failures inside
 * [windowMillis] is refused until they age out. All requests together are capped at [maxPerMinute].
 */
class RateLimiter(
    private val clock: () -> Long,
    private val maxFailures: Int = 10,
    private val windowMillis: Long = 5 * 60_000,
    private val maxPerMinute: Int = 120,
    private val maxSources: Int = 256,
) {
    private val failures = LinkedHashMap<String, ArrayDeque<Long>>()
    private val recent = ArrayDeque<Long>()

    /** Counts one request. False if it must be refused. */
    @Synchronized
    fun allow(source: String): Boolean {
        val now = clock()
        while (recent.isNotEmpty() && now - recent.first() > 60_000) recent.removeFirst()
        if (recent.size >= maxPerMinute) return false
        val f = failures[source]
        if (f != null) {
            while (f.isNotEmpty() && now - f.first() > windowMillis) f.removeFirst()
            if (f.isEmpty()) failures.remove(source) else if (f.size >= maxFailures) return false
        }
        recent.addLast(now)
        return true
    }

    @Synchronized
    fun failed(source: String) {
        val f = failures.getOrPut(source) { ArrayDeque() }
        f.addLast(clock())
        while (failures.size > maxSources) failures.remove(failures.keys.first())
    }
}
