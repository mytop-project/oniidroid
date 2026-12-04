package dev.droidtop.library

import dev.droidtop.library.scraper.isPcOrEngineGame

/** Every kind with a shared game page can open it from Mobile and Desktop too (docs/SPEC.md 7j). */
fun hasGamePage(entry: LibraryEntry): Boolean = entry.isPcOrEngineGame ||
    entry.kind == LibraryEntryKind.CONSOLE_ROM || entry.kind == LibraryEntryKind.NATIVE_ANDROID_APP
