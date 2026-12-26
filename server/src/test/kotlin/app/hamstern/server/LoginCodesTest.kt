package app.hamstern.server

import app.hamstern.server.auth.LoginCodeState
import app.hamstern.server.auth.LoginCodes
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LoginCodesTest {
    private var now = Instant.parse("2026-12-26T12:00:00Z")
    private val clock = object : Clock() {
        override fun instant() = now
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId) = this
    }
    private val codes = LoginCodes(clock)
    private val anna = UUID.randomUUID()

    @Test
    fun `a code expires after five minutes`() {
        val code = codes.create(anna)
        now += Duration.ofSeconds(299)
        assertEquals(LoginCodeState.OPEN, codes.state(anna))
        now += Duration.ofSeconds(1)
        assertEquals(LoginCodeState.NONE, codes.state(anna))
        assertNull(codes.redeem(code))
    }

    @Test
    fun `codes of different accounts do not interfere`() {
        val ben = UUID.randomUUID()
        val first = codes.create(anna)
        val second = codes.create(ben)
        assertEquals(ben, codes.redeem(second))
        assertEquals(anna, codes.redeem(first))
    }
}
