package com.obrolin

import com.obrolin.ui.chat.MdBlock
import com.obrolin.ui.chat.MdParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MdParserTest {
    @Test fun parsesTableCodeQuoteMath() {
        val md = """
            Halo
            | Model | Harga |
            |---|---:|
            | luna | Rp850 |
            | pro | Rp7.700 |

            ```kotlin
            val x = 1
            ```
            > kutipan
            $$
            E = mc^2
            $$
            ---
        """.trimIndent()
        val b = MdParser.parse(md)
        assertTrue(b[0] is MdBlock.Text)
        val t = b[1] as MdBlock.Table
        assertEquals(listOf("Model", "Harga"), t.header)
        assertEquals(2, t.rows.size)
        assertEquals("val x = 1", (b.first { it is MdBlock.Code } as MdBlock.Code).code)
        assertEquals("kutipan", (b.first { it is MdBlock.Quote } as MdBlock.Quote).text)
        assertEquals("E = mc^2", (b.first { it is MdBlock.Math } as MdBlock.Math).tex)
        assertTrue(b.any { it is MdBlock.Rule })
    }

    @Test fun unfinishedCodeWhileStreaming() {
        val b = MdParser.parse("Contoh:\n```py\nprint(1)")
        assertEquals("print(1)", (b[1] as MdBlock.Code).code)
    }
}
