package io.github.ta3hrj.elm.core

import kotlin.test.Test
import kotlin.test.assertEquals

class VodOrderTest {
    private fun film(name: String, rating: String?, year: String?, added: Long?) = VodItem(VodKind.MOVIE, name, name, "c", null, rating, year, null, added)
    private val list = listOf(film("çilek", "7,5", "2001", 2), film("Armut", null, null, null), film("Dut", "8.1", "1999-05-01", 3), film("ceviz", "x", "2020", 1))

    @Test
    fun entriesWithoutTheValueGoLast() {
        fun names(order: VodOrder) = list.sortedVod(order).map { it.name }
        assertEquals(list.map { it.name }, names(VodOrder.PLAYLIST))
        assertEquals(listOf("Dut", "çilek", "Armut", "ceviz"), names(VodOrder.RATING))
        assertEquals(listOf("ceviz", "çilek", "Dut", "Armut"), names(VodOrder.YEAR))
        assertEquals(listOf("Dut", "çilek", "ceviz", "Armut"), names(VodOrder.YEAR_OLD))
        assertEquals(listOf("Dut", "çilek", "ceviz", "Armut"), names(VodOrder.ADDED_NEW))
        assertEquals(listOf("ceviz", "çilek", "Dut", "Armut"), names(VodOrder.ADDED_OLD))
        assertEquals("Armut", names(VodOrder.NAME).first())
        assertEquals("Dut", names(VodOrder.NAME_DESC).first())
    }
}
