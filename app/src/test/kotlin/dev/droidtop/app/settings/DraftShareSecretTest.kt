package dev.droidtop.app.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class DraftShareSecretTest {
    @Test fun delayedFieldCannotSetPasswordForChangedDestination() {
        val draft = DraftShareSecret()
        val original = listOf("https://a.example.invalid", "alice")
        val changed = listOf("https://b.example.invalid", "alice")
        draft.capture(original, changed, "synthetic")
        assertEquals("", draft.forTarget(changed))
        draft.capture(original, original, "synthetic")
        assertEquals("synthetic", draft.forTarget(original))
        assertEquals("", draft.forTarget(changed))
        assertEquals("", draft.forTarget(original))
    }

    @Test fun clearForAddressChangeCannotResurrectOldDraft() {
        val draft = DraftShareSecret()
        val target = listOf("sftp", "a.example.invalid", 22, "alice")
        draft.capture(target, target, "synthetic")
        draft.clear()
        assertEquals("", draft.forTarget(target))
    }
}
