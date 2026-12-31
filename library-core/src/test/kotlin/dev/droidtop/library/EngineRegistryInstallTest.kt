package dev.droidtop.library

import org.junit.Assert.*
import org.junit.Test

class EngineRegistryInstallTest {
    @Test fun `registry retains verified app source independently from signed core and launch target`() {
        val rows = EngineRegistryParser.parse("""
            {"engines":[
              {"id":"renpy","enginehost":{"family":"renpy","context":"standard"},
               "runners":{"v":1,"enginehost":{"core":{"repo":"Droidtop/enginehost-renpy-plugin"},
                "install":{"v":1,"source":"Official Enginehost install instructions","sources":[
                  {"kind":"github","repo":"Enginehost-project/enginehost","official":true,
                   "asset":"^enginehost-latest\\.apk$"}]}}}},
              {"id":"unity","runners":{"v":1,"enginehost":{"install":{"v":1,"source":"unknown",
                "sources":[{"kind":"github","repo":"unknown/enginehost","official":true,
                            "asset":"^enginehost-latest\\.apk$"}]}}}}
            ]}
        """.trimIndent())
        assertEquals(GameEngine.RENPY, rows[0].engine)
        assertEquals("renpy", rows[0].enginehost?.engine)
        assertEquals("https://github.com/Enginehost-project/enginehost/releases/latest",
            rows[0].enginehostInstall?.releasesPage)
        assertNull(rows[1].enginehostInstall)
    }

    @Test fun `an engine row without a descriptor uses another row's verified application source`() {
        // A partial database: Godot keeps its Enginehost target but its row lost the install descriptor.
        val rows = EngineRegistryParser.parse("""
            {"engines":[
              {"id":"renpy","enginehost":{"family":"renpy","context":"standard"},
               "runners":{"v":1,"enginehost":{"install":{"v":1,"source":"Official Enginehost install instructions",
                "sources":[{"kind":"github","repo":"Droidtop/enginehost","official":true,
                            "asset":"^enginehost-latest\\.apk$"}]}}}},
              {"id":"godot","enginehost":{"family":"godot","context":"standard"}}
            ]}
        """.trimIndent())
        val page = "https://github.com/Enginehost-project/enginehost/releases/latest"
        assertEquals(GameEngine.GODOT, rows[1].engine)
        assertNull(rows[1].enginehostInstall)
        assertEquals(page, EnginehostInstallSource.of(rows, rows[1].engine)?.releasesPage)
        assertEquals(page, EnginehostInstallSource.of(rows, null)?.releasesPage)
        assertNull(EnginehostInstallSource.of(rows.drop(1), rows[1].engine))
        assertNull(EnginehostInstallSource.of(emptyList(), null))
    }
}
