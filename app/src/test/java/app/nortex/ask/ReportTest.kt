package app.nortex.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** «Сообщить о проблеме»: сообщение могут увидеть все, поэтому личного в нём быть не должно. */
class ReportTest {
    @Test fun `коды ошибок остаются как есть`() {
        listOf("503 service_unavailable", "400 missing_thought_signature", "ответ оборвался", "SSLPeerUnverifiedException", "Голос: Не получилось разобрать голос (код http_500).")
            .forEach { assertEquals(it, Report.scrub(it)) }
    }

    @Test fun `адреса в сети и ключи вырезаны`() {
        val v4 = Report.scrub("ConnectException: failed to connect to host/142.250.1.95 (port 443) from /192.168.1.5 (port 40122)")
        assertFalse(v4, "192.168" in v4 || "142.250" in v4)
        val v6 = Report.scrub("ConnectException: failed to connect to host/2a00:1450:4001:80b::200a (port 443) from /2a02:2f0e:c1::15%wlan0 (port 1)")
        assertFalse(v6, "2a00" in v6 || "2a02" in v6 || "200a" in v6)
        val key = Report.scrub("IllegalArgumentException: AIzaTest0123456789abcdefghijklmnop в заголовке")
        assertFalse(key, "AIza" in key)
        assertEquals("одна строка", Report.scrub("одна\nстрока"))
    }

    @Test fun `в сбое есть место, но нет текста`() {
        val e = RuntimeException("личный вопрос", IllegalStateException("тоже личное"))
        val trail = Report.trail(e)
        assertTrue(trail, "java.lang.RuntimeException" in trail && "java.lang.IllegalStateException" in trail && "ReportTest" in trail)
        assertFalse(trail, "лично" in trail)
    }

    @Test fun `непроверенный проект Google не путаем с неверным ключом`() {
        val body = """{"error":{"code":403,"message":"Project 1 must be verified before it can use the Gemini API Free tier.","status":"PERMISSION_DENIED","details":[{"reason":"FREE_TIER_VERIFICATION_REQUIRED"}]}}"""
        val e = Gemini.errorFrom(403, body)
        assertEquals(VERIFY, e.code)
        assertEquals(Trouble.Key, e.trouble)
        assertEquals("authentication", Gemini.errorFrom(403, """{"error":{"code":403,"message":"denied","status":"PERMISSION_DENIED"}}""").code)
    }

    @Test fun `у фото подписаны автор и лицензия`() {
        fun credit(s: String) = Picture.credit(org.json.JSONObject(s))
        assertEquals("Anna, CC BY-SA 4.0", credit("""{"creator":"Anna","license":"by-sa","license_version":"4.0"}"""))
        assertEquals("Anna, CC0", credit("""{"creator":"Anna","license":"cc0","license_version":"1.0"}"""))
        assertEquals("общественное достояние", credit("""{"creator":null,"license":"pdm","license_version":"1.0"}"""))
        assertEquals("zoo.org", Picture("t", "https://www.zoo.org/capy", "n").caption)
    }
}
