package dev.droidtop.runtime.windows

import dev.droidtop.library.StoreMarker
import dev.droidtop.library.StoreUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StoreUpdateCacheTest {
    private val context = RuntimeEnvironment.getApplication()
    private val id = "folder:CUSTOM_GAME_42"
    private val marker = StoreMarker("gog", "42", "old-build")

    @Test fun `folder result reopens only for the checked installed build`() {
        val now = System.currentTimeMillis()
        StoreUpdates.file(context).writeText(
            """{"schema":3,"checkedAt":$now,"games":{
                "$id":{"u":"A","v":"new-build","t":$now,"scope":"marker","store":"gog","game":"42","build":"old-build"},
                "steam:42":{"u":"C","t":$now,"scope":"store"},
                "folder:invalid":{"u":"A","t":$now,"scope":"marker","store":"gog","game":"42"}
            }}""",
        )
        StoreUpdates.load(context)
        assertEquals(StoreUpdate.AVAILABLE, StoreUpdates.resultFor(id, marker)?.update)
        assertEquals("new-build", StoreUpdates.resultFor(id, marker)?.latest)
        assertNull(StoreUpdates.resultFor(id, marker.copy(buildId = "new-build")))
        assertNull(StoreUpdates.resultFor(id, null))
        assertNull(StoreUpdates.resultFor("folder:invalid", marker))
        assertEquals(StoreUpdate.CURRENT, StoreUpdates.resultFor("steam:42", null)?.update)
        assertNull(StoreUpdates.resultFor("steam:42", marker))
    }

    @Test fun `legacy unbound offers are invalidated`() {
        val now = System.currentTimeMillis()
        StoreUpdates.file(context).writeText(
            """{"schema":2,"checkedAt":$now,"games":{"$id":{"u":"A","v":"new-build","t":$now}}}""",
        )
        StoreUpdates.load(context)
        assertNull(StoreUpdates.resultFor(id, marker))
        assertNull(StoreUpdates.resultFor(id, null))
    }

    @Test fun `observed marker removal stops asking for that folder but preserves skipped folders`() {
        val skipped = "folder:CUSTOM_GAME_43"
        StoreUpdates.rememberMarkers(mapOf(id to marker, skipped to marker))
        try {
            assertTrue(id in StoreUpdates.markerIds())
            StoreUpdates.rememberMarkers(mapOf(id to null))
            assertTrue(id !in StoreUpdates.markerIds())
            assertTrue(skipped in StoreUpdates.markerIds())
            StoreUpdates.rememberMarkers(mapOf(id to marker.copy(buildId = null)))
            assertTrue(id !in StoreUpdates.markerIds())
        } finally {
            StoreUpdates.rememberMarkers(mapOf(id to null, skipped to null))
        }
    }
}
