package com.aistudio.socialsphere.crmlxb.utils

import com.aistudio.socialsphere.crmlxb.model.AddressType
import com.aistudio.socialsphere.crmlxb.model.PhoneType
import com.aistudio.socialsphere.crmlxb.ui.screens.withSwappedNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Имя и фамилия из таблиц не путаются, а остальные данные выгрузки Android/Google не теряются. */
@RunWith(RobolectricTestRunner::class)
class CsvContactImportTest {

    private fun name(c: ImportContactCandidate) = listOf(c.firstName, c.middleName, c.lastName)

    @Test fun googleContactsNewExport_isReadCompletely() {
        val c = parseCsv(
            "First Name,Middle Name,Last Name,Phonetic First Name,Phonetic Middle Name,Phonetic Last Name,Name Prefix,Name Suffix,Nickname,File As," +
                "Organization Name,Organization Title,Organization Department,Birthday,Notes,Photo,Labels,E-mail 1 - Label,E-mail 1 - Value," +
                "Phone 1 - Label,Phone 1 - Value,Phone 2 - Label,Phone 2 - Value,Address 1 - Label,Address 1 - Formatted,Address 1 - Street," +
                "Address 1 - City,Address 1 - PO Box,Address 1 - Region,Address 1 - Postal Code,Address 1 - Country,Address 1 - Extended Address\n" +
                "Анна,Сергеевна,Иванова,Anna,,Ivanova,,,Аня,Неверное Имя,Ромашка,Директор,Отдел,1990-05-30,\"Первая строка\nвторая, строка\",," +
                "Семья ::: * myContacts,* Home,anna@example.com,Mobile,+7 900 111-22-33 ::: +7 900 111-22-44,Work,+7 495 000-11-22,Home," +
                "\"Ленина 5\nМосква\",Ленина 5,Москва,,,101000,Россия,кв. 7"
        ).single()
        assertEquals(listOf("Анна", "Сергеевна", "Иванова"), name(c))
        assertEquals("Anna" to "Ivanova", c.phoneticFirstName to c.phoneticLastName)
        assertEquals("Аня", c.nickname)
        assertEquals("Ромашка" to "Директор", c.companyName to c.jobTitle)
        assertEquals("1990-05-30", c.birthday)
        assertEquals("Первая строка\nвторая, строка", c.notes)
        assertEquals(listOf("Семья"), c.groupNames)
        assertEquals(
            listOf("+7 900 111-22-33" to PhoneType.MOBILE, "+7 900 111-22-44" to PhoneType.MOBILE, "+7 495 000-11-22" to PhoneType.WORK),
            c.phones.map { it.number to it.type })
        assertEquals(listOf(true, false, false), c.phones.map { it.isPrimary })
        val a = c.addresses.single()
        assertEquals(listOf("Ленина 5, кв. 7", "Москва", "101000", "Россия"), listOf(a.addressLine, a.city, a.postalCode, a.country))
        assertEquals(AddressType.HOME, a.addressType)
    }

    @Test fun googleContactsOldExport_usesGivenAndFamilyName_orSplitsTheFullName() {
        val res = parseCsv("""
            Name,Given Name,Additional Name,Family Name,Yomi Name,Given Name Yomi,Group Membership,Phone 1 - Type,Phone 1 - Value
            Иван Петров,Иван,,Петров,,,* myContacts ::: Работа,Mobile,+79000000001
            Мария Сидорова,,,,,,* myContacts,Mobile,+79000000002
        """.trimIndent())
        assertEquals(listOf("Иван", "", "Петров"), name(res[0]))
        assertEquals(listOf("Работа"), res[0].groupNames)
        assertEquals(listOf("Мария", "", "Сидорова"), name(res[1]))
    }

    @Test fun singleNameColumn_isSplitLikeThePhoneBook() {
        fun one(header: String, value: String) = name(parseCsv("$header;Телефон\n$value;+79000000001").single())
        assertEquals(listOf("Иван", "", "Петров"), one("Имя", "Иван Петров"))
        assertEquals(listOf("Иван", "Сергеевич", "Петров"), one("Полное имя", "Иван Сергеевич Петров"))
        assertEquals("отчество последним — порядок ФИО", listOf("Иван", "Сергеевич", "Петров"), one("Имя", "Петров Иван Сергеевич"))
        assertEquals(listOf("Иван", "", "Петров"), one("ФИО", "Петров Иван"))
        assertEquals(listOf("John", "", "Smith"), one("Name", "\"Smith, John\""))
        assertEquals(listOf("Мадонна", "", ""), one("Name", "Мадонна"))
        assertEquals(listOf("John", "", "Smith"), one("Contact Name", "\"John Smith, Jr.\""))
    }

    @Test fun columnOrderDoesNotMatter_andPhoneticColumnsAreNotNames() {
        val c = parseCsv("Phonetic First Name,Фамилия,Имя,Phone\nPiotr,Петров,Иван,+79000000001").single()
        assertEquals(listOf("Иван", "", "Петров"), name(c))
    }

    @Test fun outlookExport_titleIsHonorificNotJob_andUsDatesAreUnderstood() {
        val res = parseCsv(
            "Title,First Name,Middle Name,Last Name,Suffix,Company,Job Title,Business Street,Business City,Business Postal Code,Business Country/Region," +
                "Business Phone,Home Phone,Mobile Phone,Business Fax,E-mail Address,E-mail Type,E-mail Display Name,E-mail 2 Address,Birthday,Categories,Notes\n" +
                "Dr.,Ann,,Lee,,Acme,Engineer,1 Main St,Boston,02101,United States,+1 617 555 0101,+1 617 555 0102,+1 617 555 0103,+1 617 555 0104," +
                "ann@acme.com,SMTP,Ann Lee (ann@acme.com),ann@home.com,5/30/1990,Friends;Work,\n" +
                "Mr.,Bob,,Ray,,,,,,,,,,+1 617 555 0105,,,,,,4/5/1980,,")
        val c = res[0]
        assertEquals("Dr." to "Engineer", c.namePrefix to c.jobTitle)
        assertEquals("факс — не телефон", listOf(PhoneType.WORK, PhoneType.HOME, PhoneType.MOBILE), c.phones.map { it.type })
        assertEquals(listOf("ann@acme.com", "ann@home.com"), c.emails.map { it.email })
        assertEquals("1990-05-30", c.birthday)
        assertEquals("порядок месяц/день — один на файл", "1980-04-05", res[1].birthday)
        assertEquals(listOf("Friends", "Work"), c.groupNames)
        assertEquals(AddressType.WORK to "Boston", c.addresses.single().let { it.addressType to it.city })
    }

    @Test fun brokenQuote_doesNotSwallowTheRestOfTheFile() {
        val res = parseCsv("Имя,Фамилия,Телефон\nИван,\"Петров,+79000000001\nАнна,Иванова,+79000000002\nОлег,Кот,+79000000003")
        assertEquals(listOf("Иван", "Анна", "Олег"), res.map { it.firstName })
    }

    @Test fun windowsEncodedExcelFile_isReadableInRussianAndGreek() {
        val ru = "sep=;\r\nИмя;Фамилия;Телефон\r\nЖанна;Щукина;+79000000001".toByteArray(charset("windows-1251"))
        assertEquals(listOf("Жанна", "", "Щукина"), name(parseCsv(decodeCsvBytes(ru, "ru")).single()))
        val el = "Όνομα;Επώνυμο;Τηλέφωνο\r\nΕλένη;Παππά;+306900000001".toByteArray(charset("windows-1253"))
        assertEquals(listOf("Ελένη", "", "Παππά"), name(parseCsv(decodeCsvBytes(el, "el")).single()))
        assertEquals("UTF-8 не трогаем", "Имя", decodeCsvBytes("Имя".toByteArray(), "en"))
    }

    @Test fun birthdayFormats() {
        assertEquals("1990-05-30", normalizeBirthday("19900530"))
        assertEquals("1990-05-30", normalizeBirthday("30-05-1990"))
        assertEquals("--05-30", normalizeBirthday("1604-05-30"))
        assertEquals("--05-30", normalizeBirthday(" --05-30"))
        assertNull(normalizeBirthday("0/0/00"))
    }

    @Test fun swapButton_exchangesFirstAndLastName() {
        val c = ImportContactCandidate(firstName = "Петров", lastName = "Иван", middleName = "С.").withSwappedNames()
        assertEquals(listOf("Иван", "С.", "Петров"), name(c))
    }
}
