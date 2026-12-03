package com.grandma.omni.meds

import org.junit.Assert.assertEquals
import org.junit.Test

class MessageBuilderTest {

    private val intro = "Καλημέρα γιατρέ, θα ήθελα συνταγή για τα παρακάτω φάρμακα:"

    private val items = listOf(
        CountItem(id = "1", name = "Depon", quantity = 2),
        CountItem(id = "2", name = "Ασπιρίνη", quantity = 0),
        CountItem(id = "3", name = "Lipitor 20mg", quantity = 1),
    )

    @Test
    fun fullMessage_introItemsClosing_separatedByOneBlankLine() {
        val result = MessageBuilder.build(intro, items, "Μαρία Παπαδοπούλου")
        val expected = intro + "\n" +
            "\n" +
            "- Depon x2\n" +
            "- Lipitor 20mg x1\n" +
            "\n" +
            "Μαρία Παπαδοπούλου"
        assertEquals(expected, result)
    }

    @Test
    fun onlyItemsWithQuantityAboveZero_inListOrder() {
        val list = listOf(
            CountItem("a", "Zeta", 1),
            CountItem("b", "Alpha", 0),
            CountItem("c", "Beta", 3),
        )
        assertEquals("- Zeta x1\n- Beta x3", MessageBuilder.build("", list, ""))
    }

    @Test
    fun blankClosing_isSkipped() {
        val result = MessageBuilder.build(intro, items, "   ")
        assertEquals("$intro\n\n- Depon x2\n- Lipitor 20mg x1", result)
    }

    @Test
    fun blankIntro_isSkipped() {
        val result = MessageBuilder.build("  \n ", items, "Μαρία")
        assertEquals("- Depon x2\n- Lipitor 20mg x1\n\nΜαρία", result)
    }

    @Test
    fun noSelectedItems_introAndClosingOnly() {
        val none = items.map { it.copy(quantity = 0) }
        assertEquals("$intro\n\nΜαρία", MessageBuilder.build(intro, none, "Μαρία"))
    }

    @Test
    fun emptyList_introOnly() {
        assertEquals(intro, MessageBuilder.build(intro, emptyList(), ""))
    }

    @Test
    fun everythingBlank_returnsEmptyString() {
        assertEquals("", MessageBuilder.build("", emptyList(), ""))
    }

    @Test
    fun introAndClosing_areTrimmed() {
        val list = listOf(CountItem("1", "Depon", 1))
        assertEquals(
            "Γεια σας\n\n- Depon x1\n\nΕυχαριστώ",
            MessageBuilder.build("  Γεια σας \n\n", list, "\n Ευχαριστώ  "),
        )
    }

    @Test
    fun multiLineIntro_innerLinesKept() {
        val list = listOf(CountItem("1", "Depon", 1))
        assertEquals(
            "Γεια σας\nγιατρέ\n\n- Depon x1",
            MessageBuilder.build("Γεια σας\nγιατρέ", list, ""),
        )
    }

    @Test
    fun formatLine_usesDashNameAndX() {
        assertEquals("- Ασπιρίνη x12", MessageBuilder.formatLine(CountItem("1", "Ασπιρίνη", 12)))
    }
}
