package com.obrolin

import com.obrolin.data.db.ModelEntity
import com.obrolin.domain.Cost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CostTest {
    private val luna = ModelEntity("nusagate", "gpt-6-luna", 850, 4_300)

    @Test fun rupiahRoundsUp() {
        // 2000 x 850 + 500 x 4300 = 3.850.000 / 1jt = 3,85 -> Rp4
        assertEquals(4L, Cost.rupiah(2_000, 500, luna))
    }

    @Test fun unknownPriceIsNull() {
        assertNull(Cost.rupiah(1_000, 1_000, ModelEntity("x", "y")))
    }

    @Test fun formatRupiah() {
        assertEquals("Rp1.284", Cost.format(1_284))
        assertEquals("—", Cost.format(null))
    }

    @Test fun formatTokensDropsZeroDecimal() {
        assertEquals("16K", Cost.formatTokens(16_000))
        assertEquals("1,2K", Cost.formatTokens(1_240))
        assertEquals("950", Cost.formatTokens(950))
        assertEquals("1,1M", Cost.formatTokens(1_050_000))
    }
}
