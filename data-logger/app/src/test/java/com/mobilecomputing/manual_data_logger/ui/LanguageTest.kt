package com.mobilecomputing.manual_data_logger.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageTest {
    @Test
    fun englishIsTheDefault() {
        assertEquals(Language.EN, AppLanguage.current)
        assertEquals("Delete", deleteLabel())
        assertEquals("Supprimer", inFrench { deleteLabel() })
        assertEquals("after French, English again", "Delete", deleteLabel())
    }

    @Test
    fun anUnknownTag_readsAsEnglish() {
        assertEquals(Language.FR, Language.of("fr"))
        assertEquals(Language.EN, Language.of(null))
        assertEquals(Language.EN, Language.of("de"))
    }

    @Test
    fun zeroIsPluralInEnglish_singularInFrench() {
        assertEquals("0 logs", count(0, "log", "logs"))
        assertEquals("1 log", count(1, "log", "logs"))
        assertEquals("2 logs", count(2, "log", "logs"))
        assertEquals("0 log", inFrench { count(0, "log", "logs") })
        assertEquals("1 log", inFrench { count(1, "log", "logs") })
    }

    @Test
    fun numbers_followTheLanguage() {
        assertEquals("4.2 km", formatDistance(4_180.0))
        assertEquals("4,2 km", inFrench { formatDistance(4_180.0) })
    }
}
