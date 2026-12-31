package com.aistudio.socialsphere.crmlxb

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import com.aistudio.socialsphere.crmlxb.data.AppStateStore
import com.aistudio.socialsphere.crmlxb.model.*
import com.aistudio.socialsphere.crmlxb.ui.screens.AppLanguage
import com.aistudio.socialsphere.crmlxb.ui.screens.AppSettings
import com.aistudio.socialsphere.crmlxb.utils.ContactSortField
import com.aistudio.socialsphere.crmlxb.utils.SearchEngine
import com.aistudio.socialsphere.crmlxb.utils.appLocalized
import com.aistudio.socialsphere.crmlxb.utils.contactSortKey
import com.aistudio.socialsphere.crmlxb.utils.contactSortLetter
import com.aistudio.socialsphere.crmlxb.utils.parseCsv
import com.aistudio.socialsphere.crmlxb.utils.uppercaseLabel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.Locale

/** Многоязычный релиз (1.9.0): сборка, уведомления, поиск, сортировка и CSV на всех языках приложения. */
@RunWith(RobolectricTestRunner::class)
class ReleaseLocalizationTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Before fun setup() { AppSettings.init(ctx); AppStateStore.contacts.clear() }

    @After fun cleanup() {
        AppSettings.currentLanguage.value = AppLanguage.ENGLISH
        AppStateStore.contacts.clear()
    }

    private fun localized(lang: AppLanguage): Context =
        ctx.createConfigurationContext(Configuration(ctx.resources.configuration).apply { setLocale(Locale(lang.code)) })

    private fun contact(first: String, last: String = "", phone: String? = null) = Contact(
        id = first + last, firstName = first, lastName = last,
        phones = listOfNotNull(phone?.let { ContactPhone("p$first", first + last, it, PhoneType.MOBILE, true) }),
        photoUri = null, relationshipType = RelationshipType.FRIEND, connectionLevel = ConnectionLevel.NORMAL,
        importanceLevel = ImportanceLevel.NORMAL, socialRole = SocialRole.REGULAR,
        communicationRhythm = CommunicationRhythm.NO_SCHEDULE, createdAt = "2026-01-01", updatedAt = "2026-01-01",
    )

    @Test fun buildKeepsEveryAppLanguage_andDoesNotSplitTheBundleByLanguage() {
        val gradle = listOf(File("build.gradle.kts"), File("app/build.gradle.kts")).first { it.exists() }.readText()
        val declared = Regex("""resourceConfigurations \+= listOf\(([^)]*)\)""").find(gradle)!!.groupValues[1]
            .split(",").map { it.trim().trim('"') }.toSet()
        assertEquals(AppLanguage.values().map { it.code }.toSet(), declared)
        assertTrue(gradle.contains("language { enableSplit = false }"))
    }

    @Test fun backgroundTexts_useTheLanguageChosenInTheApp_notTheSystemOne() {
        AppSettings.currentLanguage.value = AppLanguage.GERMAN
        assertEquals("Heute Geburtstag", ctx.appLocalized().getString(R.string.notif_birthday_today_title))
        AppSettings.currentLanguage.value = AppLanguage.GREEK
        assertEquals(localized(AppLanguage.GREEK).getString(R.string.notif_birthday_today_title),
            ctx.appLocalized().getString(R.string.notif_birthday_today_title))
    }

    @Test fun ownCsvExportHeader_isImportableInEveryLanguage() {
        AppLanguage.values().forEach { lang ->
            val header = localized(lang).getString(R.string.export_csv_contacts_header)
            val c = parseCsv("$header\nAnna,Miller,+49301234567,a@b.de,Acme,CEO,Berlin,FRIEND,KEY").single()
            assertEquals("$lang first", "Anna", c.firstName)
            assertEquals("$lang last", "Miller", c.lastName)
            assertEquals("$lang phone", "+49301234567", c.phones.single().number)
            assertEquals("$lang email", "a@b.de", c.emails.single().email)
            assertEquals("$lang company", "Acme", c.companyName)
            assertEquals("$lang title", "CEO", c.jobTitle)
        }
    }

    @Test fun csvWithSemicolonsAndBom_likeEuropeanExcel_isImported() {
        val c = parseCsv("\uFEFFVorname;Nachname;Telefon\nJan;\"Peters; Dr.\";030 123456").single()
        assertEquals("Jan", c.firstName)
        assertEquals("Peters; Dr.", c.lastName)
        assertEquals("030 123456", c.phones.single().number)
    }

    @Test fun phoneSearch_ignoresFormatting_butShortOrTextQueriesDoNotMatchDigits() {
        AppStateStore.contacts.add(contact("Anna", phone = "+30 694 123-45-67"))
        assertEquals(1, SearchEngine.searchContacts("6941234567").size)
        assertEquals(1, SearchEngine.searchContacts("694 1234").size)
        assertEquals(0, SearchEngine.searchContacts("abc694").size)
        assertEquals(0, SearchEngine.searchContacts("999888").size)
    }

    @Test fun accentedNames_sortUnderTheirBaseLetter_cyrillicStaysAsIs() {
        val f = ContactSortField.FIRST_NAME
        assertEquals("E", contactSortLetter(contact("Émile"), f))
        assertEquals("Α", contactSortLetter(contact("Άννα"), f))
        assertEquals("Й", contactSortLetter(contact("Йонас"), f))
        assertTrue(contactSortKey(contact("Émile"), f) < contactSortKey(contact("Zoe"), f))
    }

    @Test fun greekSectionLabels_loseTheAccentInCapitals_otherLanguagesKeepTheirs() {
        assertEquals("ΣΚΟΝΑΚΙ", "Σκονάκι".uppercaseLabel())
        assertEquals("ΣΗΜΑΝΤΙΚΟ ΝΑ ΘΥΜΑΣΑΙ", "Σημαντικό να θυμάσαι".uppercaseLabel())
        assertEquals("ΟΙΚΟΓΕΝΕΙΑ", "Οικογένεια".uppercaseLabel())
        assertEquals("ΜΑΪΟΣ", "Μάιος".uppercaseLabel())
        assertEquals("ΤΑΪΖΩ", "ταΐζω".uppercaseLabel())
        assertEquals("ΝΑΙ Ή ΟΧΙ", "Ναι ή όχι".uppercaseLabel())
        assertEquals("DONNÉES", "Données".uppercaseLabel())
        assertEquals("ЕЩЁ ЙОД", "ещё йод".uppercaseLabel())
    }

    @Test fun labelWithValue_hasASpaceBeforeTheColonOnlyInFrench() {
        AppLanguage.values().forEach { lang ->
            val expected = if (lang == AppLanguage.FRENCH) "Allergies\u00A0: noix" else "Allergies: noix"
            assertEquals(expected, localized(lang).getString(R.string.label_value, "Allergies", "noix"))
        }
    }
}
