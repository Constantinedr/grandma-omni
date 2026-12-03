package com.grandma.omni.meds

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CountListLogicTest {

    private val depon = CountItem("1", "Depon", 0)
    private val aspirin = CountItem("2", "Ασπιρίνη", 3)
    private val lipitor = CountItem("3", "Lipitor", 99)
    private val list = listOf(depon, aspirin, lipitor)

    // ---- add --------------------------------------------------------------------------

    @Test
    fun add_trimsName_appendsAtEnd_withQuantityZero() {
        val result = CountListLogic.add(list, "  Xanax  ", "new")
        assertEquals(EditStatus.OK, result.status)
        assertEquals(4, result.items.size)
        assertEquals(CountItem("new", "Xanax", 0), result.items.last())
    }

    @Test
    fun add_collapsesInnerWhitespace() {
        val result = CountListLogic.add(emptyList(), "Lipitor   20  mg", "x")
        assertEquals("Lipitor 20 mg", result.items.single().name)
    }

    @Test
    fun add_blank_isIgnored() {
        val result = CountListLogic.add(list, "   \n ", "new")
        assertEquals(EditStatus.BLANK, result.status)
        assertEquals(list, result.items)
    }

    @Test
    fun add_caseInsensitiveDuplicate_isIgnored() {
        val result = CountListLogic.add(list, " DEPON ", "new")
        assertEquals(EditStatus.DUPLICATE, result.status)
        assertEquals(list, result.items)
    }

    @Test
    fun add_greekDuplicate_ignoresCaseAndAccents() {
        assertEquals(EditStatus.DUPLICATE, CountListLogic.add(list, "ΑΣΠΙΡΙΝΗ", "n").status)
        assertEquals(EditStatus.DUPLICATE, CountListLogic.add(list, "ασπιρινη", "n").status)
        assertEquals(EditStatus.DUPLICATE, CountListLogic.add(list, "ασπιρίνη", "n").status)
    }

    @Test
    fun duplicate_finalSigmaMatchesSigma() {
        val items = listOf(CountItem("1", "Φάρμακο πίεσης", 0))
        assertTrue(CountListLogic.isDuplicate(items, "ΦΑΡΜΑΚΟ ΠΙΕΣΗΣ"))
    }

    @Test
    fun differentNames_areNotDuplicates() {
        assertFalse(CountListLogic.isDuplicate(list, "Depon Maxx"))
    }

    // ---- remove / rename --------------------------------------------------------------

    @Test
    fun remove_removesOnlyThatId() {
        assertEquals(listOf(depon, lipitor), CountListLogic.remove(list, "2"))
    }

    @Test
    fun remove_unknownId_unchanged() {
        assertEquals(list, CountListLogic.remove(list, "nope"))
    }

    @Test
    fun rename_ok_keepsIdQuantityAndPosition() {
        val result = CountListLogic.rename(list, "2", "  Aspirin Cardio ")
        assertEquals(EditStatus.OK, result.status)
        assertEquals(CountItem("2", "Aspirin Cardio", 3), result.items[1])
        assertEquals(3, result.items.size)
    }

    @Test
    fun rename_toOwnNameWithDifferentCase_isAllowed() {
        val result = CountListLogic.rename(list, "1", "DEPON")
        assertEquals(EditStatus.OK, result.status)
        assertEquals("DEPON", result.items[0].name)
    }

    @Test
    fun rename_toAnotherItemsName_isRejected() {
        val result = CountListLogic.rename(list, "1", "lipitor")
        assertEquals(EditStatus.DUPLICATE, result.status)
        assertEquals(list, result.items)
    }

    @Test
    fun rename_blank_isRejected() {
        val result = CountListLogic.rename(list, "1", "   ")
        assertEquals(EditStatus.BLANK, result.status)
        assertEquals(list, result.items)
    }

    @Test
    fun rename_unknownId_notFound() {
        assertEquals(EditStatus.NOT_FOUND, CountListLogic.rename(list, "zzz", "X").status)
    }

    // ---- quantities -------------------------------------------------------------------

    @Test
    fun increment_addsOne() {
        assertEquals(1, CountListLogic.increment(list, "1")[0].quantity)
    }

    @Test
    fun increment_clampsAt99() {
        assertEquals(99, CountListLogic.increment(list, "3")[2].quantity)
    }

    @Test
    fun decrement_subtractsOne() {
        assertEquals(2, CountListLogic.decrement(list, "2")[1].quantity)
    }

    @Test
    fun decrement_clampsAtZero() {
        assertEquals(0, CountListLogic.decrement(list, "1")[0].quantity)
    }

    @Test
    fun setQuantity_isClamped() {
        assertEquals(0, CountListLogic.setQuantity(list, "2", -5)[1].quantity)
        assertEquals(99, CountListLogic.setQuantity(list, "2", 150)[1].quantity)
        assertEquals(42, CountListLogic.setQuantity(list, "2", 42)[1].quantity)
    }

    @Test
    fun quantityChange_onlyAffectsThatItem() {
        val result = CountListLogic.increment(list, "1")
        assertEquals(aspirin, result[1])
        assertEquals(lipitor, result[2])
    }

    @Test
    fun increment_unknownId_unchanged() {
        assertEquals(list, CountListLogic.increment(list, "nope"))
    }

    @Test
    fun clampQuantity_bounds() {
        assertEquals(0, CountListLogic.clampQuantity(-1))
        assertEquals(0, CountListLogic.clampQuantity(0))
        assertEquals(99, CountListLogic.clampQuantity(99))
        assertEquals(99, CountListLogic.clampQuantity(Int.MAX_VALUE))
    }

    @Test
    fun resetQuantities_setsAllToZero_keepsItems() {
        val result = CountListLogic.resetQuantities(list)
        assertEquals(listOf("1", "2", "3"), result.map { it.id })
        assertTrue(result.all { it.quantity == 0 })
    }

    @Test
    fun selected_returnsOnlyPositiveQuantities() {
        assertEquals(listOf(aspirin, lipitor), CountListLogic.selected(list))
    }

    // ---- ordering ---------------------------------------------------------------------

    @Test
    fun moveUp_swapsWithPrevious() {
        assertEquals(listOf(aspirin, depon, lipitor), CountListLogic.moveUp(list, "2"))
    }

    @Test
    fun moveUp_firstItem_unchanged() {
        assertSame(list, CountListLogic.moveUp(list, "1"))
    }

    @Test
    fun moveDown_swapsWithNext() {
        assertEquals(listOf(depon, lipitor, aspirin), CountListLogic.moveDown(list, "2"))
    }

    @Test
    fun moveDown_lastItem_unchanged() {
        assertSame(list, CountListLogic.moveDown(list, "3"))
    }

    @Test
    fun move_unknownId_unchanged() {
        assertSame(list, CountListLogic.moveUp(list, "nope"))
        assertSame(list, CountListLogic.moveDown(list, "nope"))
    }

    @Test
    fun operations_doNotMutateInput() {
        val original = list.toList()
        CountListLogic.moveDown(list, "1")
        CountListLogic.increment(list, "1")
        CountListLogic.resetQuantities(list)
        assertEquals(original, list)
    }
}
