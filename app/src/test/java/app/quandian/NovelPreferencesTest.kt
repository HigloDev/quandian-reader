package app.quandian

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.quandian.core.model.DocKind
import app.quandian.ui.reader.*
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NovelPreferencesTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun readingStyleSurvivesReopenAndIsScopedToFileFormat() {
        val epubStyle = NovelPreferences(size = 34, face = NovelFace.SANS, line = NovelSpacing.LOOSE,
            tracking = NovelSpacing.COMPACT, daylight = NovelPaper.BEAN, night = true, turn = NovelTurn.CURL, brightness = .42f)
        NovelPreferenceStore(context).save(DocKind.EPUB, epubStyle)
        val reopened = NovelPreferenceStore(context)
        assertEquals(epubStyle, reopened.read(DocKind.EPUB))
        assertEquals(NovelPaper.BEAN, reopened.read(DocKind.EPUB).copy(night = false).palette)
        assertEquals(NovelPreferences(), reopened.read(DocKind.TEXT))
    }

    @Test fun bookmarksRememberExactOffsetsForEachBookAndCanBeRemoved() {
        val first = NovelPreferenceStore(context)
        first.setBookmark("book-one", 70, true)
        first.setBookmark("book-one", 5, true)
        first.setBookmark("book-two", 5, true)
        val again = NovelPreferenceStore(context)
        assertEquals(listOf(5, 70), again.bookmarks("book-one"))
        assertEquals(listOf(70), again.setBookmark("book-one", 5, false))
        assertEquals(listOf(70), again.setBookmark("book-one", 5, false))
        assertEquals(listOf(5), again.bookmarks("book-two"))
        assertEquals(listOf(70), NovelPreferenceStore(context).bookmarks("book-one"))
    }
}
