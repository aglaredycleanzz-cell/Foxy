package io.phoneagent.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TaskUrlParserTest {
    @Test
    fun extractsHttpsUrlFromArabicTask() {
        assertEquals(
            "https://example.com/path",
            TaskUrlParser.extractHttpUrl("افتح https://example.com/path")
        )
    }

    @Test
    fun trimsTrailingArabicAndEnglishPunctuation() {
        assertEquals(
            "https://example.com",
            TaskUrlParser.extractHttpUrl("افتح https://example.com،")
        )
        assertEquals(
            "https://example.com",
            TaskUrlParser.extractHttpUrl("open https://example.com.")
        )
    }

    @Test
    fun acceptsHttpAndHttpsOnly() {
        assertEquals("http://example.com", TaskUrlParser.extractHttpUrl("http://example.com"))
        assertNull(TaskUrlParser.extractHttpUrl("ftp://example.com"))
        assertNull(TaskUrlParser.extractHttpUrl("javascript:alert(1)"))
    }

    @Test
    fun rejectsMissingHostAndEmbeddedCredentials() {
        assertNull(TaskUrlParser.extractHttpUrl("https://"))
        assertNull(TaskUrlParser.extractHttpUrl("https://user:pass@example.com"))
    }

    @Test
    fun returnsNullWhenTaskHasNoUrl() {
        assertNull(TaskUrlParser.extractHttpUrl("افحص بناء المشروع"))
    }
}
