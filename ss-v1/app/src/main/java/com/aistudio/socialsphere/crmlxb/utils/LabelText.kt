package com.aistudio.socialsphere.crmlxb.utils

import java.text.Normalizer

private val STANDALONE_ETA = Regex("(?<!\\p{L})Η\u0301(?!\\p{L})")
private val HIATUS = Regex("([ΑΕΗΟ])\u0301([ΙΥ])(?![\u0301\u0308])")
private val TONOS = Regex("([ΑΕΗΙΟΥΩ]\u0308?)\u0301")

/**
 * Заглавные буквы для подписей разделов. Отличие от [String.uppercase] только в греческом: прописные
 * пишутся без тоноса («Σημαντικό» → «ΣΗΜΑΝΤΙΚΟ»). Если тонос разделял две гласные, вместо него нужна
 * диэреза («Μάιος» → «ΜΑΪΟΣ»). Отдельный союз «ή» сохраняет знак, иначе он совпадёт с артиклем «Η».
 */
fun String.uppercaseLabel(): String {
    val upper = uppercase()
    if (upper.none { it in '\u0370'..'\u03FF' }) return upper
    val decomposed = Normalizer.normalize(upper, Normalizer.Form.NFD)
        .replace(STANDALONE_ETA, KEPT_ETA)
        .replace(HIATUS, "$1$2\u0308")
        .replace(TONOS, "$1")
        .replace(KEPT_ETA, "Η\u0301")
    return Normalizer.normalize(decomposed, Normalizer.Form.NFC)
}

/** Временная метка из области частного использования Unicode: в тексте не встречается. */
private const val KEPT_ETA = "\uE000"
