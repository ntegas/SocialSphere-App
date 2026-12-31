package com.aistudio.socialsphere.crmlxb.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Подготовка кадра и выбор языков для сканера визиток (сам Tesseract в JVM-тестах недоступен). */
class BusinessCardOcrTest {
    private val w = 240
    private val h = 150
    private fun isInk(x: Int, y: Int) = x in 40..200 && y in 40..110 && x % 12 < 3

    /** Визитка со «строками» и тенью: правая сторона вдвое светлее левой. */
    private fun card(paper: Int, ink: Int) = IntArray(w * h) { i ->
        val x = i % w; val y = i / w
        ((if (isInk(x, y)) ink else paper) * (0.5 + 0.5 * x / w)).toInt()
    }

    private fun assertDarkTextOnLightPaper(gray: IntArray) {
        val out = BusinessCardOcr.evenLight(gray, w, h)
        val ink = out.indices.filter { isInk(it % w, it / w) }.map { out[it] }
        val paper = out.indices.filter { val x = it % w; val y = it / w; x in 40..200 && y in 40..110 && !isInk(x, y) }.map { out[it] }
        assertTrue("текст темнее бумаги везде, и в тени тоже: ${ink.max()} / ${paper.min()}", ink.max() + 40 < paper.min())
    }

    @Test fun shadow_doesNotHideTheText() = assertDarkTextOnLightPaper(card(paper = 240, ink = 60))

    @Test fun lightTextOnDarkCard_becomesDarkTextOnLight() = assertDarkTextOnLightPaper(card(paper = 60, ink = 230))

    @Test fun languages_followTheAlphabetOfTheCard_notOnlyTheApp() {
        assertEquals("rus+eng", BusinessCardOcr.languagesFor("Анна Иванова a.ivanova@sever-veter.ru", "en"))
        assertEquals("ell+eng", BusinessCardOcr.languagesFor("Γεώργιος Παπαδόπουλος g.papad@aigaio.gr", "ru"))
        assertEquals("deu+eng", BusinessCardOcr.languagesFor("Jorg Muller", "de"))
        assertEquals("eng+deu+fra+spa+por", BusinessCardOcr.languagesFor("John Smith", "ru"))
    }

    @Test fun rotation_isChosenByConfidentLetters_notByOneLuckyWord() {
        val upright = BusinessCardOcr.confidentLetters("Anna Ivanova Engineer", intArrayOf(80, 85, 75))
        val sideways = BusinessCardOcr.confidentLetters("I — ooz\n:", intArrayOf(96, 40, 10, 5))
        assertTrue(upright > sideways)
    }
}
