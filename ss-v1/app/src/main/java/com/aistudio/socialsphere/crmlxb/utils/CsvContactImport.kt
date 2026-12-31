package com.aistudio.socialsphere.crmlxb.utils

import com.aistudio.socialsphere.crmlxb.data.ContactChannelDedup
import com.aistudio.socialsphere.crmlxb.model.*
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.UUID

/**
 * CSV-импорт контактов. Понимает выгрузку Google/Android Контактов (новую — First Name/Last Name/Labels и старую —
 * Name/Given Name/Family Name/Group Membership), Outlook, собственный экспорт на всех языках приложения и простые
 * таблицы, где всё имя лежит в одной колонке. Имя раскладывается так же, как в импорте из телефонной книги.
 */

/** Байты файла → текст. Excel в России/Греции сохраняет CSV не в UTF-8, а в кодировке Windows. */
internal fun decodeCsvBytes(bytes: ByteArray, languageCode: String = Locale.getDefault().language): String {
    fun starts(vararg b: Int) = bytes.size >= b.size && b.indices.all { bytes[it] == b[it].toByte() }
    if (starts(0xFF, 0xFE)) return String(bytes, Charsets.UTF_16LE)
    if (starts(0xFE, 0xFF)) return String(bytes, Charsets.UTF_16BE)
    return try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: java.nio.charset.CharacterCodingException) {
        val name = when (languageCode) {
            "ru", "uk", "be", "bg" -> "windows-1251"
            "el" -> "windows-1253"
            else -> "windows-1252"
        }
        String(bytes, runCatching { Charset.forName(name) }.getOrDefault(Charsets.ISO_8859_1))
    }
}

private fun norm(h: String): String =
    h.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

private val H_FIRST = setOf("имя", "firstname", "first name", "given name", "givenname", "forename",
    "όνομα", "nombre", "vorname", "prénom", "prenom", "nome")
private val H_LAST = setOf("фамилия", "lastname", "last name", "family name", "familyname", "surname",
    "επώνυμο", "επίθετο", "apellido", "apellidos", "sobrenome", "nachname", "familienname", "nom", "nom de famille")
private val H_MIDDLE = setOf("отчество", "среднее имя", "второе имя", "middle name", "middlename", "additional name",
    "πατρώνυμο", "segundo nombre", "zweiter vorname", "deuxième prénom", "nome do meio")
private val H_FULL = setOf("name", "full name", "fullname", "display name", "contact name", "contact", "название",
    "полное имя", "имя и фамилия", "имя фамилия", "контакт", "ονοματεπώνυμο", "nombre completo", "nombre y apellidos",
    "vollständiger name", "anzeigename", "nom complet", "nome completo")
/** Порядок «фамилия имя отчество» назван прямо в заголовке. */
private val H_FULL_LAST_FIRST = setOf("фио", "ф и о", "фамилия имя", "фамилия и имя", "фамилия имя отчество", "last name first name")
private val H_PREFIX = setOf("name prefix", "prefix", "приставка", "обращение")
private val H_SUFFIX = setOf("name suffix", "suffix", "суффикс")
private val H_NICK = setOf("nickname", "псевдоним", "прозвище", "ник", "apodo", "spitzname", "surnom", "apelido", "ψευδώνυμο")
private val H_BIRTHDAY = setOf("birthday", "birth date", "birthdate", "date of birth", "дата рождения", "день рождения",
    "γενέθλια", "ημερομηνία γέννησης", "cumpleaños", "fecha de nacimiento", "geburtstag", "geburtsdatum",
    "anniversaire", "date de naissance", "aniversário", "data de nascimento")
private val H_NOTES = setOf("notes", "note", "заметки", "заметка", "примечание", "примечания", "комментарий",
    "σημειώσεις", "notas", "notizen", "notiz", "remarques")
private val H_LABELS = setOf("labels", "group membership", "categories", "groups", "группы", "группа", "ярлыки", "метки",
    "ομάδες", "grupos", "gruppen", "groupes")
private val H_CITY = setOf("город", "city", "πόλη", "ciudad", "cidade", "stadt", "ville")
private val H_STREET = setOf("адрес", "улица", "address", "street", "διεύθυνση", "dirección", "endereço", "adresse", "straße")
private val H_COUNTRY = setOf("страна", "country", "χώρα", "país", "land", "pays")
private val H_POSTAL = setOf("индекс", "почтовый индекс", "postal code", "zip", "zip code", "τ κ", "código postal", "cep", "plz", "code postal")
private val H_COMPANY = setOf("компания", "company", "организация", "εταιρεία", "empresa", "firma", "entreprise", "organization", "organisation")
private val H_JOB = setOf("должность", "job title", "position", "job", "θέση", "cargo", "poste")

private val NOT_FIRST_NAME = listOf("org", "company", "компан", "файл", "file", "middle", "last", "family", "фамил", "sobrenome",
    "nachname", "empresa", "entreprise", "firma", "phonetic", "yomi", "prefix", "suffix", "nick", "spouse", "assistant", "manager")

/** Записи CSV: ячейка в кавычках может содержать разделитель и переносы строк (многострочные заметки/адреса). */
private fun csvRecords(text: String, delimiter: Char): List<List<String>>? {
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val cell = StringBuilder()
    var quoted = false
    var i = 0
    fun endCell() { row.add(cell.toString()); cell.setLength(0) }
    fun endRow() { endCell(); if (row.any { it.isNotBlank() }) rows.add(row); row = mutableListOf() }
    while (i < text.length) {
        val c = text[i]
        when {
            quoted && c == '"' && i + 1 < text.length && text[i + 1] == '"' -> { cell.append('"'); i++ }
            quoted && c == '"' -> quoted = false
            quoted -> cell.append(c)
            // Кавычка открывает ячейку только в её начале: «ООО "Ромашка"» без экранирования — просто текст.
            c == '"' && cell.isBlank() -> { cell.setLength(0); quoted = true }
            c == delimiter -> endCell()
            c == '\n' -> endRow()
            c == '\r' -> if (i + 1 >= text.length || text[i + 1] != '\n') endRow()
            else -> cell.append(c)
        }
        i++
    }
    if (quoted) return null // непарная кавычка: иначе весь остаток файла стал бы одной ячейкой
    endRow()
    return rows
}

private fun readRecords(text: String, delimiter: Char): List<List<String>> =
    csvRecords(text, delimiter)
        ?: text.lines().filter { it.isNotBlank() }.flatMap { line ->
            csvRecords(line, delimiter) ?: csvRecords(line.replace("\"", ""), delimiter).orEmpty()
        }

internal data class SplitName(val first: String, val middle: String, val last: String, val suffix: String = "")

private val NAME_SUFFIXES = setOf("jr", "sr", "ii", "iii", "iv", "phd", "md", "мл", "ст")
private val PATRONYMIC = Regex(".{2,}(ович|евич|ьич|овна|евна|ична|инична)$", RegexOption.IGNORE_CASE)

/** Имя одной строкой → части, как в импорте телефонной книги: 1 слово — имя, 2 — имя и фамилия, 3+ — с серединой.
 *  «Фамилия, Имя» и «Фамилия Имя Отчество» распознаются отдельно. */
internal fun splitFullName(full: String, lastNameFirst: Boolean = false): SplitName {
    val clean = full.trim().replace(Regex("\\s+"), " ")
    if (clean.isEmpty()) return SplitName("", "", "")
    val comma = clean.indexOf(',')
    if (comma > 0) {
        val before = clean.substring(0, comma).trim()
        val after = clean.substring(comma + 1).trim()
        if (norm(after).replace(" ", "") in NAME_SUFFIXES) return splitFullName(before, lastNameFirst).copy(suffix = after)
        if (after.isNotEmpty()) {
            val w = after.split(" ")
            return SplitName(w.first(), w.drop(1).joinToString(" "), before)
        }
        return splitFullName(before, lastNameFirst)
    }
    val w = clean.split(" ")
    return when {
        w.size == 1 -> SplitName(w[0], "", "")
        w.size == 2 && PATRONYMIC.matches(w[1]) && !lastNameFirst -> SplitName(w[0], w[1], "")
        w.size == 3 && PATRONYMIC.matches(w[2]) -> SplitName(w[1], w[2], w[0])
        lastNameFirst -> SplitName(w[1], w.drop(2).joinToString(" "), w[0])
        else -> SplitName(w.first(), w.subList(1, w.size - 1).joinToString(" "), w.last())
    }
}

private fun phoneTypeOf(label: String): PhoneType = when {
    listOf("mobile", "cell", "мобил", "κινητ", "móvil", "celular", "mobil", "portable").any { it in label } -> PhoneType.MOBILE
    listOf("work", "business", "company", "рабоч", "εργασ", "trabajo", "trabalho", "arbeit", "geschäft", "travail").any { it in label } -> PhoneType.WORK
    listOf("home", "домаш", "σπίτι", "casa", "privat", "domicile").any { it in label } -> PhoneType.HOME
    label.isBlank() -> PhoneType.MOBILE
    else -> PhoneType.OTHER
}

private fun emailTypeOf(label: String): EmailType = when {
    listOf("work", "business", "рабоч", "εργασ", "trabajo", "trabalho", "arbeit", "travail").any { it in label } -> EmailType.WORK
    label.isBlank() || listOf("home", "personal", "домаш", "личн", "σπίτι", "casa", "privat", "domicile").any { it in label } -> EmailType.PERSONAL
    else -> EmailType.OTHER
}

private fun addressTypeOf(label: String): AddressType = when {
    listOf("work", "business", "рабоч", "εργασ", "trabajo", "trabalho", "arbeit", "travail").any { it in label } -> AddressType.WORK
    label.isBlank() || listOf("home", "домаш", "σπίτι", "casa", "privat", "domicile").any { it in label } -> AddressType.HOME
    else -> AddressType.OTHER
}

private class AddressColumns(
    val label: Int = -1, val fixedLabel: String = "", val formatted: Int = -1, val street: Int = -1,
    val extended: Int = -1, val city: Int = -1, val region: Int = -1, val postal: Int = -1, val country: Int = -1,
)

fun parseCsv(content: String): List<ImportContactCandidate> {
    var text = content.removePrefix("\uFEFF").trimStart('\r', '\n')
    // Excel: служебная первая строка «sep=;»
    val sepLine = Regex("^sep=(.)\\r?\\n", RegexOption.IGNORE_CASE).find(text)
    if (sepLine != null) text = text.substring(sepLine.range.last + 1)
    val headerLine = text.lineSequence().firstOrNull { it.isNotBlank() } ?: return emptyList()
    // Excel в большинстве европейских локалей сохраняет CSV через «;».
    val delimiter = sepLine?.groupValues?.get(1)?.single()
        ?: listOf(',', ';', '\t').maxByOrNull { d -> headerLine.count { it == d } } ?: ','

    val records = readRecords(text, delimiter)
    if (records.size < 2) return emptyList()
    val headers = records[0].map(::norm)

    fun exact(names: Set<String>): Int = headers.indexOfFirst { it in names }
    fun loose(parts: List<String>, exclude: List<String>): Int =
        headers.indexOfFirst { h -> parts.any { it in h } && exclude.none { it in h } }

    // Точное название колонки всегда важнее похожего: «Phonetic First Name» или «File As» не должны стать именем.
    val idxLast = exact(H_LAST).let { if (it >= 0) it else loose(listOf("last name", "family name", "surname", "фамили", "nachname", "apellido", "sobrenome", "επώνυμ"),
        listOf("phonetic", "yomi", "имя", "spouse")) }
    val idxLastFirst = exact(H_FULL_LAST_FIRST)
    val idxFull = exact(H_FULL)
    val idxFirst = exact(H_FIRST).let { i ->
        when {
            i >= 0 -> i
            idxFull >= 0 || idxLastFirst >= 0 -> -1
            else -> loose(listOf("first name", "given name", "имя", "vorname", "nombre", "prénom", "όνομα", "name"), NOT_FIRST_NAME)
        }
    }
    val idxMiddle = exact(H_MIDDLE)
    val idxPrefix = exact(H_PREFIX)
    val idxSuffix = exact(H_SUFFIX)
    val idxNick = exact(H_NICK)
    val idxPhonFirst = headers.indexOfFirst { it == "phonetic first name" || it == "given name yomi" || it == "phonetic given name" }
    val idxPhonMiddle = headers.indexOfFirst { it == "phonetic middle name" || it == "additional name yomi" }
    val idxPhonLast = headers.indexOfFirst { it == "phonetic last name" || it == "family name yomi" }
    val idxBirthday = exact(H_BIRTHDAY)
    val idxNotes = exact(H_NOTES)
    val idxLabels = exact(H_LABELS)
    val idxCompany = exact(H_COMPANY).let { i ->
        if (i >= 0) i else headers.indexOfFirst { it == "organization name" || Regex("organization \\d+ name").matches(it) }
            .let { j -> if (j >= 0) j else loose(listOf("company", "компан", "организац", "organiz", "εταιρ", "empresa", "firma", "entreprise"),
                listOf("title", "type", "должн", "depart", "symbol", "location", "phone", "yomi", "phonetic", "label", "street", "address", "main")) }
    }
    val idxJob = exact(H_JOB).let { i ->
        if (i >= 0) i else headers.indexOfFirst { it == "organization title" || Regex("organization \\d+ title").matches(it) }
            .let { j -> if (j >= 0) j else exact(setOf("title")).let { k -> if (k >= 0) k else loose(listOf("job", "position", "должн", "title"), listOf("phone")) } }
    }
    // В выгрузке Outlook рядом с «Job Title» есть «Title» — это обращение (Mr./Dr.), а не должность.
    val idxHonorific = if (idxPrefix >= 0) idxPrefix else exact(setOf("title")).takeIf { it >= 0 && it != idxJob } ?: -1

    // Телефоны и почты: «Phone 1 - Value» + «Phone 1 - Label/Type», «Home Phone 2», «E-mail 2 Address», «Телефон»…
    fun channelColumns(word: Regex, exclude: Regex): List<Triple<Int, Int, String>> =
        headers.mapIndexedNotNull { i, h ->
            if (!word.containsMatchIn(h) || exclude.containsMatchIn(h)) return@mapIndexedNotNull null
            val n = Regex("^(phone|e mail) (\\d+) value$").find(h)
            val labelIdx = if (n == null) -1 else headers.indexOfFirst {
                it == "${n.groupValues[1]} ${n.groupValues[2]} label" || it == "${n.groupValues[1]} ${n.groupValues[2]} type"
            }
            val fixed = if (n != null) "" else h
            Triple(i, labelIdx, fixed)
        }
    val generic = Regex("^(phone|telephone|tel|телефон|номер|номер телефона|phone number|primary phone|e ?mail|e ?mail address|почта|τηλέφωνο|teléfono|telefone|telefon|téléphone|correo|correo electrónico)( \\d+)?( address)?$")
    val phoneCols = channelColumns(
        Regex("phone|mobile|телефон|номер|τηλέφωνο|κινητό|teléfono|telefone|telefon|téléphone|móvil|celular|handy|\\btel\\b"),
        Regex("label|type|тип|fax|факс|pager|phonetic|telex|isdn|tty|radio|assistant|callback|e ?mail"))
    val emailCols = channelColumns(
        Regex("e ?mail|почта|correo|courriel"), Regex("label|type|тип|display name|\\bsend\\b"))

    val addressCols = buildList {
        val numbers = headers.mapNotNull { Regex("^address (\\d+) ").find(it)?.groupValues?.get(1) }.distinct()
        numbers.forEach { n ->
            fun c(vararg names: String) = headers.indexOfFirst { h -> names.any { h == "address $n $it" } }
            add(AddressColumns(label = c("label", "type"), formatted = c("formatted"), street = c("street"),
                extended = c("extended address"), city = c("city"), region = c("region"),
                postal = c("postal code"), country = c("country")))
        }
        listOf("home", "business", "other").forEach { p ->
            fun c(vararg names: String) = headers.indexOfFirst { h -> names.any { h == "$p $it" } }
            val col = AddressColumns(fixedLabel = p, street = c("street"), city = c("city"), region = c("state"),
                postal = c("postal code"), country = c("country region", "country"))
            if (maxOf(col.street, col.city, col.postal, col.country) >= 0) add(col)
        }
        if (isEmpty()) {
            val simple = AddressColumns(street = exact(H_STREET), city = exact(H_CITY), postal = exact(H_POSTAL), country = exact(H_COUNTRY))
            if (maxOf(simple.street, simple.city) >= 0) add(simple)
        }
    }
    val relationCols = headers.mapNotNull { Regex("^relation (\\d+) value$").find(it)?.groupValues?.get(1) }.map { n ->
        headers.indexOf("relation $n value") to headers.indexOfFirst { it == "relation $n label" || it == "relation $n type" }
    }

    val rows = records.drop(1)
    // Порядок «день/месяц» — один на весь файл: хватает одной даты, которая возможна только как «месяц/день».
    val monthFirst = idxBirthday >= 0 && rows.any { r ->
        Regex("^(\\d{1,2})[ ./-](\\d{1,2})[ ./-]\\d{4}$").find(r.getOrElse(idxBirthday) { "" }.trim())
            ?.let { it.groupValues[1].toInt() <= 12 && it.groupValues[2].toInt() > 12 } == true
    }

    return rows.mapNotNull { cols ->
        fun col(idx: Int) = if (idx >= 0 && idx < cols.size) cols[idx].trim() else ""
        fun multi(idx: Int) = col(idx).split(" ::: ").map { it.trim() }.filter { it.isNotEmpty() }

        var first = col(idxFirst)
        var last = col(idxLast)
        var middle = col(idxMiddle)
        var suffix = col(idxSuffix)
        if (first.isBlank() && last.isBlank()) {
            // Всё имя в одной колонке
            val split = if (col(idxLastFirst).isNotBlank()) splitFullName(col(idxLastFirst), lastNameFirst = true)
                else splitFullName(col(idxFull))
            first = split.first; last = split.last
            if (middle.isBlank()) middle = split.middle
            if (suffix.isBlank()) suffix = split.suffix
        } else if (idxLast < 0 && last.isBlank() && first.contains(' ')) {
            // Колонки фамилии в файле нет: в «Имя» лежит «Иван Петров»
            val split = splitFullName(first)
            first = split.first; last = split.last
            if (middle.isBlank()) middle = split.middle
            if (suffix.isBlank()) suffix = split.suffix
        }
        val nickname = col(idxNick)
        if (first.isBlank() && last.isBlank()) first = nickname

        val id = UUID.randomUUID().toString()
        val phones = ContactChannelDedup.dedupePhones(phoneCols.flatMap { (i, labelIdx, header) ->
            val label = if (generic.matches(header)) "" else header.ifEmpty { norm(col(labelIdx)) }
            multi(i).filter { v -> v.any(Char::isDigit) }.map { v ->
                ContactPhone(UUID.randomUUID().toString(), id, v, phoneTypeOf(label), false)
            }
        }).mapIndexed { i, p -> p.copy(isPrimary = i == 0) }
        val emails = ContactChannelDedup.dedupeEmails(emailCols.flatMap { (i, labelIdx, header) ->
            val label = if (generic.matches(header)) "" else header.ifEmpty { norm(col(labelIdx)) }
            multi(i).filter { '@' in it }.map { v ->
                ContactEmail(UUID.randomUUID().toString(), id, v, emailTypeOf(label), false)
            }
        }).mapIndexed { i, e -> e.copy(isPrimary = i == 0) }

        if (first.isBlank() && last.isBlank() && phones.isEmpty() && emails.isEmpty()) return@mapNotNull null

        val addresses = addressCols.mapNotNull { a ->
            val city = col(a.city)
            val country = col(a.country)
            val street = listOf(col(a.street), col(a.extended)).filter { it.isNotBlank() }.joinToString(", ")
            val line = street.ifBlank { if (city.isBlank()) col(a.formatted) else "" }.replace(Regex("\\s*[\\r\\n]+\\s*"), ", ")
            if (line.isBlank() && city.isBlank()) return@mapNotNull null
            Address(
                id = UUID.randomUUID().toString(), ownerType = AddressOwnerType.CONTACT, ownerId = id,
                addressType = addressTypeOf(a.fixedLabel.ifEmpty { norm(col(a.label)) }),
                addressLine = line, city = city, country = country,
                postalCode = col(a.postal).ifBlank { null }, district = col(a.region).ifBlank { null },
            )
        }
        val labels = col(idxLabels).split(" ::: ", ";").map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("*") }.distinct()

        ImportContactCandidate(
            id = id,
            firstName = first, lastName = last, middleName = middle,
            namePrefix = col(idxHonorific), nameSuffix = suffix, nickname = nickname,
            phoneticFirstName = col(idxPhonFirst), phoneticMiddleName = col(idxPhonMiddle), phoneticLastName = col(idxPhonLast),
            phones = phones, emails = emails,
            companyName = col(idxCompany).ifBlank { null },
            jobTitle = col(idxJob).ifBlank { null },
            addresses = addresses,
            birthday = normalizeBirthday(col(idxBirthday), monthFirst),
            notes = col(idxNotes).ifBlank { null },
            groupNames = labels,
            relations = relationCols.mapNotNull { (v, l) ->
                col(v).takeIf { it.isNotBlank() }?.let { ImportedRelation(it, csvRelationRole(norm(col(l)))) }
            },
            source = "CSV",
        )
    }
}

/** Подпись связи из CSV → роль приложения (роли — данные на русском, см. androidRelationRole). */
private fun csvRelationRole(label: String): String = when (label) {
    "spouse", "partner", "domestic partner", "супруг", "супруга", "партнер", "партнёр" -> "Партнёр"
    "father", "отец" -> "Отец"
    "mother", "мать" -> "Мать"
    "brother", "брат" -> "Брат"
    "sister", "сестра" -> "Сестра"
    "friend", "друг" -> "Друг"
    "manager", "assistant", "руководитель", "помощник" -> "Коллега"
    else -> "Родственник"
}
