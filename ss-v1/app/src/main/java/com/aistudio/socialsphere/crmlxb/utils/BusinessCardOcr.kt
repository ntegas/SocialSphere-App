package com.aistudio.socialsphere.crmlxb.utils

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * OCR-слой сканера визиток на Tesseract (Tesseract4Android, Apache-2.0).
 *
 * Языковые данные (fast-модели всех языков приложения) вшиты в assets/tessdata и при первом запуске копируются в
 * приватную папку — Tesseract умеет читать только с ФС, не из assets.
 *
 * Два прохода. Черновой (уменьшенный кадр, три алфавита сразу) находит, как повёрнута визитка и каким алфавитом она
 * написана. Чистовой читает кадр нужными языками: на смеси «eng+rus+ell» Tesseract путает одинаковые буквы разных
 * алфавитов, а немецких, французских, испанских и португальских букв в ней нет вовсе.
 *
 * Результат — «сырой» текст, который дальше раскладывает [BusinessCardParser].
 */
object BusinessCardOcr {
    private const val ROUGH_LANGS = "eng+rus+ell"
    private val LANG_FILES = listOf("eng", "rus", "ell", "deu", "fra", "spa", "por")
    private const val ROUGH_SIDE = 800
    private const val FINE_SIDE = 1600

    /** Копирует traineddata из assets в filesDir/tesseract/tessdata и возвращает dataPath (родитель tessdata). */
    private fun ensureTessData(context: Context): String {
        val dataPath = File(context.filesDir, "tesseract")
        val tessdata = File(dataPath, "tessdata")
        if (!tessdata.exists()) tessdata.mkdirs()
        LANG_FILES.forEach { lang ->
            val out = File(tessdata, "$lang.traineddata")
            if (!out.exists() || out.length() == 0L) {
                // Через временный файл: прерванное копирование не оставит обрезанную модель, которая потом «есть».
                val part = File(tessdata, "$lang.part")
                context.assets.open("tessdata/$lang.traineddata").use { input -> part.outputStream().use { input.copyTo(it) } }
                if (!part.renameTo(out)) part.delete()
            }
        }
        return dataPath.absolutePath
    }

    /**
     * Распознаёт текст визитки на изображении. Тяжёлая операция — выполняется на фоновом диспетчере.
     * [appLanguage] — код языка приложения. Возвращает распознанный текст (может быть пустым).
     */
    suspend fun recognize(context: Context, bitmap: Bitmap, appLanguage: String = "en"): String = withContext(Dispatchers.Default) {
        try {
            val dataPath = ensureTessData(context)
            val rough = prepare(bitmap, ROUGH_SIDE)
            var degrees = 0
            var bestScore = -1
            var roughText = ""
            withTess(dataPath, ROUGH_LANGS) { tess ->
                // Визитка могла лечь в кадр боком или вверх ногами: берём поворот, где уверенно прочитано больше всего букв.
                // (Средняя уверенность обманывает: одно случайное «слово» на боковом кадре бывает увереннее целой визитки.)
                for (d in intArrayOf(0, 90, 180, 270)) {
                    tess.setImage(rotated(rough, d))
                    val text = tess.getUTF8Text().orEmpty()
                    val score = confidentLetters(text, tess.wordConfidences() ?: IntArray(0))
                    if (score > bestScore) { bestScore = score; degrees = d; roughText = text }
                }
            }
            var result = ""
            withTess(dataPath, languagesFor(roughText, appLanguage)) { tess ->
                tess.setImage(rotated(prepare(bitmap, FINE_SIDE), degrees))
                result = tess.getUTF8Text().orEmpty().trim()
            }
            result.ifBlank { roughText.trim() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("BusinessCardOcr", "recognition failed", e)
            ""
        }
    }

    private inline fun withTess(dataPath: String, langs: String, block: (TessBaseAPI) -> Unit) {
        val tess = TessBaseAPI()
        try {
            if (!tess.init(dataPath, langs, TessBaseAPI.OEM_LSTM_ONLY)) return
            // Разрозненные короткие строки по углам визитки — режим «разреженный текст», а не страница.
            tess.pageSegMode = TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT
            block(tess)
        } finally {
            tess.recycle()
        }
    }

    /** Сколько букв и цифр прочитано в словах с уверенностью от 60%. */
    internal fun confidentLetters(text: String, confidences: IntArray): Int =
        text.split(Regex("\\s+")).filter { it.isNotEmpty() }
            .filterIndexed { i, _ -> (confidences.getOrNull(i) ?: 0) >= 60 }
            .sumOf { w -> w.count { it.isLetterOrDigit() } }

    /** Языки чистового прохода по алфавиту чернового текста. Почта и сайт всегда латиницей, поэтому eng есть везде. */
    internal fun languagesFor(roughText: String, appLanguage: String): String {
        val cyrillic = roughText.count { it in '\u0400'..'\u04FF' }
        val greek = roughText.count { it in '\u0370'..'\u03FF' }
        val latin = roughText.count { it in 'a'..'z' || it in 'A'..'Z' }
        return when {
            cyrillic > greek && cyrillic * 4 > latin -> "rus+eng"
            greek * 4 > latin -> "ell+eng"
            else -> when (appLanguage) {
                "de" -> "deu+eng"
                "fr" -> "fra+eng"
                "es" -> "spa+eng"
                "pt" -> "por+eng"
                else -> "eng+deu+fra+spa+por"
            }
        }
    }

    private fun rotated(src: Bitmap, degrees: Int): Bitmap {
        if (degrees == 0) return src
        val matrix = android.graphics.Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    /** Кадр нужного размера с выровненным светом. */
    private fun prepare(src: Bitmap, longSide: Int): Bitmap {
        val k = longSide.toFloat() / maxOf(src.width, src.height)
        val w = (src.width * k).toInt().coerceAtLeast(1)
        val h = (src.height * k).toInt().coerceAtLeast(1)
        val scaled = if (w == src.width && h == src.height) src else Bitmap.createScaledBitmap(src, w, h, true)
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val p = pixels[i]
            pixels[i] = (299 * ((p shr 16) and 0xFF) + 587 * ((p shr 8) and 0xFF) + 114 * (p and 0xFF)) / 1000
        }
        val even = evenLight(pixels, w, h)
        for (i in even.indices) even[i] = (0xFF shl 24) or (even[i] * 0x010101)
        return Bitmap.createBitmap(even, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Убирает тень и блик и делает тёмную визитку светлой: из яркости вычитается местный фон, остаток делится на местный
     * контраст. Полутона СОХРАНЯЮТСЯ. Прежний порог «чёрное/белое» (Sauvola) рвал тонкие буквы, а светлый текст на тёмном
     * фоне терял почти целиком: на тестовых визитках без него верно читается почти вдвое больше строк.
     */
    internal fun evenLight(gray: IntArray, w: Int, h: Int): IntArray {
        val radius = (minOf(w, h) / 12).coerceAtLeast(1)
        val mean = boxMean(w, h, radius) { gray[it].toDouble() }
        // Тёмная визитка: в середине кадра большинство точек тёмные (фон), а средняя яркость выше из-за светлых букв.
        val histogram = IntArray(256)
        var count = 0
        var sum = 0L
        for (y in h / 6 until h - h / 6) for (x in w / 6 until w - w / 6) {
            val v = gray[y * w + x].coerceIn(0, 255)
            histogram[v]++; count++; sum += v
        }
        var median = 0
        var seen = 0
        while (median < 255) { seen += histogram[median]; if (seen * 2 >= count) break; median++ }
        val dark = count > 0 && median < 110 && median < sum.toDouble() / count

        val variance = boxMean(w, h, radius) { i -> (gray[i] - mean[i]).let { d -> (d * d).toDouble() } }
        return IntArray(w * h) { i ->
            val diff = if (dark) mean[i] - gray[i] else gray[i] - mean[i]
            val contrast = maxOf(kotlin.math.sqrt(variance[i]), 12f)
            (200 + diff / contrast * 45).toInt().coerceIn(0, 255)
        }
    }

    /** Среднее в квадратном окне за O(1) на точку (интегральное изображение). */
    private inline fun boxMean(w: Int, h: Int, r: Int, value: (Int) -> Double): FloatArray {
        val stride = w + 1
        val integral = DoubleArray(stride * (h + 1))
        for (y in 0 until h) {
            var row = 0.0
            for (x in 0 until w) {
                row += value(y * w + x)
                integral[(y + 1) * stride + x + 1] = integral[y * stride + x + 1] + row
            }
        }
        val out = FloatArray(w * h)
        for (y in 0 until h) {
            val y0 = maxOf(y - r, 0); val y1 = minOf(y + r, h - 1) + 1
            for (x in 0 until w) {
                val x0 = maxOf(x - r, 0); val x1 = minOf(x + r, w - 1) + 1
                val s = integral[y1 * stride + x1] - integral[y0 * stride + x1] - integral[y1 * stride + x0] + integral[y0 * stride + x0]
                out[y * w + x] = (s / ((y1 - y0) * (x1 - x0))).toFloat()
            }
        }
        return out
    }

    /**
     * Оценка размытости кадра (variance of Laplacian — стандартная быстрая метрика
     * фокуса/резкости). Резкий текст даёт высокую дисперсию градиента, размытый —
     * низкую. Используется ДО дорогого OCR, чтобы отсеять явно нечёткие снимки и
     * попросить переснять, а не молча скормить Tesseract кашу и получить билиберду
     * на выходе без объяснения причины владельцу.
     */
    fun isBlurry(bitmap: Bitmap): Boolean {
        val maxDim = 500
        val scale = maxDim.toFloat() / maxOf(bitmap.width, bitmap.height)
        val small = if (scale < 1f)
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true)
        else bitmap
        val w = small.width
        val h = small.height
        if (w < 3 || h < 3) return false
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        val gray = IntArray(w * h) { i ->
            val p = pixels[i]
            (((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF)) / 3
        }
        var sum = 0.0
        var sumSq = 0.0
        var count = 0
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                // Дискретный лапласиан (4-связность): |4·центр − 4 соседа|.
                val lap = 4 * gray[y * w + x] - gray[(y - 1) * w + x] - gray[(y + 1) * w + x] -
                    gray[y * w + x - 1] - gray[y * w + x + 1]
                sum += lap
                sumSq += lap.toDouble() * lap
                count++
            }
        }
        if (count == 0) return false
        val mean = sum / count
        val variance = sumSq / count - mean * mean
        // Порог подобран по практике сообщества OCR/CV для «resize-to-500px» масштаба
        // (тот же порядок величины, что типичные примеры blur-detection на Laplacian);
        // не абсолютная истина — компромисс между «пропустить размытое» и «дёргать
        // пользователя на резких, но контрастных по свету кадрах».
        return variance < 60.0
    }
}
