path = "/root/wt-acquireui/shell-gamepad/src/main/kotlin/dev/droidtop/shell/gamepad/GamelistOptionsMenu.kt"
s = open(path, encoding="utf-8").read()

# 1) imports
old_import = "import dev.droidtop.library.scraper.scrapeSystemArtwork\n"
assert old_import in s
new_import = old_import + (
    "import dev.droidtop.library.integrations.AcquireContentSources\n"
    "import dev.droidtop.library.settings.CatalogScreen\n"
)
s = s.replace(old_import, new_import, 1)

# 2) state: acquireScreen
old_state = "    var busy by remember { mutableStateOf(false) }\n    var status by remember { mutableStateOf<String?>(null) }\n"
assert old_state in s
new_state = old_state + (
    "    // Non-null while the \"Get games\" screen (AcquireContentSources,\n"
    "    // docs/SPEC.md 12/12a) is up -- rendered by the SAME generic\n"
    "    // CatalogNavigator Gaming's own Settings section uses, so real\n"
    "    // controller/touch text entry and a focusable results list come\n"
    "    // for free rather than a second hand-built input widget here.\n"
    "    var acquireScreen by remember { mutableStateOf<CatalogScreen?>(null) }\n"
)
s = s.replace(old_state, new_state, 1)

# 3) action list: add "Get games" alongside "Scrape this system"/"Import gamelist.xml"
old_actions = '''            if (systemId != null) {
                add("Launch screen: " + (systemLaunchScreen?.label ?: "Ask"))
                add("Scrape this system")
                add("Import gamelist.xml")
            }'''
assert old_actions in s
new_actions = '''            if (systemId != null) {
                add("Launch screen: " + (systemLaunchScreen?.label ?: "Ask"))
                add("Scrape this system")
                add("Import gamelist.xml")
                add("Get games")
            }'''
s = s.replace(old_actions, new_actions, 1)

# 4) activate() branch
old_branch = '''            STORES_AND_FOLDERS -> {
                onDismiss()
                onOpenStores()
            }
            "Close" -> onDismiss()'''
assert old_branch in s
new_branch = '''            "Get games" -> {
                if (busy) return
                val id = systemId ?: return
                busy = true
                scope.launch {
                    val folder = withContext(Dispatchers.IO) { consoleFoldersFor(id).firstOrNull() }
                    busy = false
                    if (folder == null) {
                        status = "No folder for $groupLabel in any games root."
                    } else {
                        acquireScreen = AcquireContentSources.systemScreen(id, groupLabel, folder)
                    }
                }
            }
            STORES_AND_FOLDERS -> {
                onDismiss()
                onOpenStores()
            }
            "Close" -> onDismiss()'''
s = s.replace(old_branch, new_branch, 1)

# 5) render: short-circuit into CatalogNavigator while acquireScreen is set,
# BEFORE the Dialog(onDismissRequest = onDismiss) { MenuPanel(...) } block.
old_render_start = "    Dialog(onDismissRequest = onDismiss) {\n        MenuPanel("
assert old_render_start in s
new_render_start = (
    "    val openAcquireScreen = acquireScreen\n"
    "    if (openAcquireScreen != null) {\n"
    "        Dialog(onDismissRequest = { acquireScreen = null }) {\n"
    "            CatalogNavigator(\n"
    "                root = openAcquireScreen,\n"
    "                onExit = {\n"
    "                    acquireScreen = null\n"
    "                    // A download may have just landed a real file in\n"
    "                    // this system's folder -- rescan so it shows up,\n"
    "                    // same as every other library-changing action here.\n"
    "                    onScraped()\n"
    "                },\n"
    "            )\n"
    "        }\n"
    "        return\n"
    "    }\n\n"
    + old_render_start
)
s = s.replace(old_render_start, new_render_start, 1)

open(path, "w", encoding="utf-8").write(s)
print("patched gamelist menu OK")
