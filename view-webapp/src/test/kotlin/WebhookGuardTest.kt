package org.jeudego.pairgoth.test

import org.jeudego.pairgoth.web.Webhook
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.net.InetAddress
import java.net.UnknownHostException
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A tournament's own website is typed by any user: the server must not reach internal addresses for it. */
class WebhookGuardTest : TestBase() {

    @Test
    fun `internal addresses are refused`() {
        listOf(
            "127.0.0.1", "0.0.0.0", "10.1.2.3", "172.17.0.1", "192.168.1.1", "169.254.169.254", "100.64.0.1",
            "198.18.0.1", "224.0.0.1", "255.255.255.255",
            "::1", "::", "fe80::1", "fd00::1", "::ffff:127.0.0.1", "64:ff9b::7f00:1", "2002:7f00:1::1"
        ).forEach { assertFalse(Webhook.isPublic(InetAddress.getByName(it)), "$it must be refused") }
    }

    @Test
    fun `public addresses are allowed`() {
        listOf("1.1.1.1", "91.121.0.1", "2606:4700:4700::1111")
            .forEach { assertTrue(Webhook.isPublic(InetAddress.getByName(it)), "$it must be allowed") }
    }

    @Test
    fun `an own website is only called on a public https address`() {
        fun own(url: String) = Webhook.Target(url, "secret", true)
        assertThrows<IllegalArgumentException> { Webhook.call(own("http://example.org"), "GET", "/health") }
        assertThrows<UnknownHostException> { Webhook.call(own("https://127.0.0.1:8080"), "GET", "/health") }
        assertThrows<UnknownHostException> { Webhook.call(own("https://[::1]"), "GET", "/health") }
        assertThrows<UnknownHostException> { Webhook.call(own("https://localhost"), "GET", "/health") }
    }
}
