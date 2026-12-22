package app.nortex.ask

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CircleTest {
    private val room = Rect(0f, 0f, 1000f, 2000f)

    @Test fun `кружок берём с запасом`() =
        assertEquals(Rect(90f, 190f, 410f, 510f), around(listOf(Offset(100f, 300f), Offset(250f, 200f), Offset(400f, 350f), Offset(200f, 500f)), room, 10f, 50f))

    @Test fun `подчёркнутая строка получает высоту`() =
        assertEquals(Rect(90f, 250f, 610f, 350f), around(listOf(Offset(100f, 300f), Offset(600f, 300f)), room, 10f, 100f))

    @Test fun `за край экрана не выходим`() =
        assertEquals(Rect(0f, 0f, 1000f, 2000f), around(listOf(Offset(2f, 3f), Offset(999f, 1998f)), room, 10f, 50f))

    @Test fun `скопированное помним пять минут`() {
        val now = 10_000_000L
        assertTrue(AskActivity.justCopied(now - 1_000, now))
        assertTrue(AskActivity.justCopied(now - 5 * 60_000, now))
        assertFalse(AskActivity.justCopied(now - 5 * 60_000 - 1, now))
        assertFalse("телефон не сказал, когда скопировали", AskActivity.justCopied(0, now))
        assertFalse("часы перевели назад", AskActivity.justCopied(now + 60_000, now))
    }
}
