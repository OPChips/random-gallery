package ke.zoetrope.data

import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LibraryTest {
    private val prefs = Prefs(RuntimeEnvironment.getApplication())

    private fun photo(id: Long, bucket: String = "a") = Photo(
        id, Uri.parse("content://test/$id"), "$id.jpg", "/x/$bucket/$id.jpg", bucket, bucket, 1000 - id, 10, 10
    )

    private fun library(vararg photos: Photo) = Library(prefs) { photos.toList() }.also { runBlocking { it.scan() } }

    private fun five() = library(photo(1), photo(2), photo(3), photo(4, "b"), photo(5, "b"))

    @Test fun speedDefaultsToThreeSecondsAndMigratesLegacyValues() {
        assertEquals(3f, library().speed)
        val cases = mapOf(1f to 2f, 2f to 2f, 3f to 3f, 5f to 5f, 10f to 5f, 12f to 5f, 20f to 5f)
        cases.forEach { (stored, expected) ->
            prefs.putFloat(SKeys.SPEED, stored)
            assertEquals("stored=$stored", expected, library().speed)
            assertEquals("persisted after loading $stored", expected, prefs.getFloat(SKeys.SPEED, -1f))
        }
    }

    @Test fun jumpWhilePlayingShowsThatPhoto() {
        val lib = five()
        lib.startPlay()
        val target = lib.photos.last()
        lib.jumpTo(target)
        assertEquals(target.id, lib.current()?.id)
    }

    @Test fun ignoringWhilePlayingKeepsTheRestOfTheRound() {
        val lib = five()
        lib.startPlay()
        lib.advance(1); lib.advance(1)
        val before = lib.queue.map { it.id }
        val gone = lib.current()!!.id
        lib.setIgnored(gone, true)
        assertEquals(before - gone, lib.queue.map { it.id })
        assertEquals(before[3], lib.current()?.id)
    }

    @Test fun loopStopEndsAfterOneRound() {
        val lib = five()
        lib.setLoop("stop")
        lib.startPlay()
        repeat(5) { lib.advance(1) }
        assertFalse(lib.playing)
        assertEquals(1, lib.finished)
    }

    @Test fun unfavouritingLastPhotoInFavScopeKeepsIndexInRange() {
        val lib = five()
        lib.toggleFav(1); lib.toggleFav(2)
        lib.setScope("fav")
        lib.setIdx(1)
        lib.toggleFav(2)
        assertEquals(0, lib.idx)
        assertEquals(1L, lib.current()?.id)
    }

    @Test fun startupNewestLeavesAScopeThatDoesNotContainIt() {
        val lib = five()
        lib.setScope("bucket:b")
        lib.setStartup("newest")
        lib.openStartupShot()
        assertEquals("all", lib.scope)
        assertEquals(1L, lib.current()?.id)
    }

    @Test fun startupLastRestoresThePhoto() {
        val lib = five()
        lib.saveLast(lib.photos[3])
        lib.setStartup("last")
        lib.openStartupShot()
        assertEquals(4L, lib.current()?.id)
    }

    @Test fun hiddenFolderLeavesThePool() {
        val lib = five()
        lib.setHidden("b", true)
        assertTrue(lib.pool().none { it.bucketId == "b" })
    }
}
