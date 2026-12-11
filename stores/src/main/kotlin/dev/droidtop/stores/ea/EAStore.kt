package dev.droidtop.stores.ea

import android.content.Context
import com.droiddeck.launcher.stores.ea.EaNative
import dev.droidtop.library.stores.StoreGame
import dev.droidtop.library.stores.StoreLibrary
import dev.droidtop.library.stores.StoreProgress
import dev.droidtop.library.stores.StoreSignIn
import dev.droidtop.library.stores.StoreSignInKind
import dev.droidtop.library.stores.StoreSyncs
import dev.droidtop.library.stores.StoreHolding
import dev.droidtop.library.stores.StoreInstallJob
import dev.droidtop.library.stores.StoreLaunch
import dev.droidtop.net.AtomicWrite
import dev.droidtop.runtime.util.runCatchingCancellable
import dev.droidtop.stores.util.StoreFiles
import dev.droidtop.stores.util.StoreHttp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

/**
 * The EA app's library as a [StoreLibrary] (docs/SPEC.md 7g, "Stores", mytop-project/tracker#335), after Lutris's EA app
 * service (GPL-3.0, `lutris/services/ea_app.py`): the person signs in on EA's own page using DroidDeck's EA desktop
 * client flow (PKCE, one-time state and refresh tokens), and EA's GraphQL service lists the account's PC base games (`ownedGameProducts`) and their titles and art
 * (`gameProducts`, `legacyOffers` for each one's content id). Direct installs use DroidDeck's unchanged native
 * download engine; launcher metadata comes from the build's installer manifest.
 */
class EAStore : StoreLibrary {
    private val installLocks = ConcurrentHashMap<String, Mutex>()
    private fun installLock(id: String) = installLocks.getOrPut(id) { Mutex() }
    override val id = "ea"
    override val label = "EA app"
    override val siteUrl = "https://www.ea.com/"

    override val webPages = dev.droidtop.library.stores.StoreWebPages(
        home = "https://www.ea.com/games/library",
        hosts = listOf("ea.com"),
        searchPage = "https://www.ea.com/search?q=",
        accountLibrary = "https://www.ea.com/games/library",
    )

    override val signInKind = StoreSignInKind.WEB_PAGE

    override val installUnavailableReason: String?
        get() = EA_ENGINE_UNAVAILABLE.takeIf { com.droiddeck.launcher.stores.StoresNative.loadResult == false }

    private fun authFile(context: Context) = EaAuth.authFile(context)
    private fun libraryFile(context: Context) = EaAuth.libraryFile(context)

    private val pending = java.util.concurrent.atomic.AtomicReference<EaAuth.Pending?>()

    override fun signedIn(context: Context): Boolean = EaAuth.signedIn(context)
    override fun accountName(context: Context): String? = EaAuth.load(context)?.displayName?.takeIf { it.isNotBlank() }

    /** The qrc callback is captured by StoreSignInActivity before WebView tries to load it. */
    override fun signIn(context: Context): StoreSignIn {
        val attempt = EaAuth.begin(context)
        pending.set(attempt)
        return StoreSignIn.WebPage(
            url = attempt.url,
            isReturnPage = ::isReturnPage,
            codeInUrl = { address -> callbackSecret(address, attempt.state) },
        )
    }

    override suspend fun completeSignIn(context: Context, secret: String): Result<String?> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val attempt = pending.get() ?: error("Start the EA sign-in again")
            val reply = JSONObject(secret)
            check(reply.optString("state") == attempt.state) { "This answer is not from the EA sign-in you started" }
            val code = reply.getString("code").takeIf { it.isNotBlank() } ?: error("EA did not return a sign-in code")
            check(pending.compareAndSet(attempt, null)) { "This EA sign-in is no longer active. Start it again." }
            EaAuth.exchange(context, code, attempt)
        }.getOrElse { return@withContext Result.failure(it) }
        StoreSyncs.run(context, this@EAStore).onFailure { Timber.tag(TAG).w(it, "First EA library read failed") }
        Result.success(null)
    }

    override suspend fun signOut(context: Context): Result<Unit> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            pending.set(null)
            EaAuth.signOut(context)
            Unit
        }
    }

    override suspend fun sync(context: Context): Result<Int> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val owner = EaAuth.libraryOwner(context) ?: error("Sign in to the EA app again")
            var token = EaAuth.accessToken(context, owner) ?: error("Sign in to the EA app again")
            fun queryLibrary(query: String, variables: JSONObject): String {
                fun queryForOwner(): String {
                    check(EaAuth.libraryOwner(context) == owner) {
                        "The EA account changed during refresh. Refresh the current account again."
                    }
                    return graphql(token, query, variables)
                }
                return try {
                    queryForOwner()
                } catch (_: SignedOut) {
                    token = EaAuth.refreshNow(context, token, owner) ?: error("Sign in to the EA app again")
                    queryForOwner()
                }
            }

            val offers = ArrayList<String>()
            val seenCursors = HashSet<String>()
            var next: String? = null
            do {
                ensureActive()
                check(seenCursors.size < MAX_LIBRARY_PAGES - 1) { "EA returned too many library pages. Try refreshing again." }
                next?.let { check(seenCursors.add(it)) { "EA sent the same library page twice. Try refreshing again." } }
                val variables = JSONObject().put("limit", 100).apply { next?.let { put("next", it) } }
                val body = queryLibrary(ENTITLEMENTS, variables)
                val page = entitlementsOf(body)
                offers += page.first
                next = page.second
            } while (next != null)
            val installedOffers = EaInstalls.read(context).associate { it.id to it.offerId }
            val games = offers.distinct().chunked(100).flatMap { chunk ->
                ensureActive()
                productsOf(queryLibrary(OFFERS, JSONObject().put("offerIds", JSONArray(chunk))))
            }.groupBy { it.id }.map { (gameId, candidates) ->
                candidates.firstOrNull { it.offerId == installedOffers[gameId] } ?: candidates.first()
            }
            val library = encode(games)
            EaAuth.saveLibrary(context, owner) {
                ensureActive()
                AtomicWrite.text(libraryFile(context), library)
            }
            games.size
        }
    }

    override suspend fun games(context: Context): List<StoreGame> = withContext(Dispatchers.IO) {
        EaNative.ready()
        val owned = readLibrary(context).associateBy { it.id }
        val installs = EaInstalls.read(context).associateBy { it.id }
        (owned.keys + installs.keys).map { gameId ->
            val game = owned[gameId]
            val install = installs[gameId]
            val folder = install?.let { completedFolder(context, it) }
            StoreGame(store = id, gameId = gameId, title = game?.title ?: install!!.title,
                installed = folder != null, installPath = folder?.absolutePath, sizeBytes = install?.sizeBytes ?: 0,
                artUrl = game?.artUrl ?: install?.art,
                installedVersion = install?.version?.takeIf { folder != null && it.isNotBlank() },
                holding = if (game != null) StoreHolding.OWNED else StoreHolding.NOT_OWNED)
        }
    }

    private fun readLibrary(context: Context, expected: EaAuth.LibraryOwner? = null): List<Game> =
        EaAuth.readLibrary(context, expected)?.let(::decode).orEmpty()

    override suspend fun installedPath(context: Context, gameId: String): String? = withContext(Dispatchers.IO) {
        EaInstalls.read(context).firstOrNull { it.id == gameId }?.let { completedFolder(context, it)?.absolutePath }
    }

    private fun completedFolder(context: Context, row: EaInstall): File? {
        if (!row.complete) return null
        return runCatching {
            val folder = EaInstalls.ownedFolder(row)
            val marker = File(folder, StoreInstallJob.IN_PROGRESS_MARKER).toPath()
            if (java.nio.file.Files.notExists(marker, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                folder
            } else {
                withCompletedFolder(context, row) { it }
            }
        }.getOrNull()
    }

    private fun <T> withCompletedFolder(context: Context, row: EaInstall, use: (File) -> T): T {
        val lock = installLock(row.id)
        check(lock.tryLock()) { "This EA game's files are being changed. Wait for the operation to finish." }
        try {
            check(EaInstalls.read(context).firstOrNull { it.id == row.id } == row) {
                "This EA install changed. Refresh the library and try again."
            }
            val folder = EaInstalls.ownedFolder(row)
            clearProgressMarker(folder, row.id)
            return use(folder)
        } finally {
            lock.unlock()
        }
    }

    private fun clearProgressMarker(folder: File, gameId: String) {
        val marker = File(folder, StoreInstallJob.IN_PROGRESS_MARKER)
        val path = marker.toPath()
        val noFollow = java.nio.file.LinkOption.NOFOLLOW_LINKS
        check(java.nio.file.Files.notExists(path, noFollow) ||
            (java.nio.file.Files.isRegularFile(path, noFollow) && marker.readText() == gameId && marker.delete())
        ) {
            "Could not clear the EA install progress marker. Check that the games folder is writable."
        }
    }

    override suspend fun install(context: Context, gameId: String, root: File, progress: StoreProgress): String = withContext(Dispatchers.IO) {
        installLock(gameId).withLock {
        ensureActive()
        check(EaNative.ready()) { EA_ENGINE_UNAVAILABLE }
        val owner = EaAuth.libraryOwner(context) ?: error("Sign in to EA before installing this game")
        fun checkAccount() {
            check(EaAuth.libraryOwner(context) == owner) {
                "The EA account changed during installation. Refresh the current library and try again."
            }
        }
        val game = readLibrary(context, owner).firstOrNull { it.id == gameId } ?: error("EA no longer lists this game. Refresh its library first.")
        check(game.offerId.isNotBlank()) { "Refresh the EA library once before installing this game" }
        val existing = EaInstalls.read(context).firstOrNull { it.id == gameId }
        existing?.let(EaInstalls::ownedFolder)
        var token = EaAuth.accessToken(context, owner) ?: error("Sign in to EA before installing this game")
        fun <T> requestForInstall(request: (String) -> T): T =
            try {
                checkAccount()
                request(token)
            } catch (e: EaApiException) {
                if (e.status != 401) throw e
                token = EaAuth.refreshNow(context, token, owner) ?: error("Sign in to EA again")
                checkAccount()
                try {
                    request(token)
                } catch (retryFailure: EaApiException) {
                    if (retryFailure.status != 401) throw retryFailure
                    throw IllegalStateException("EA rejected the refreshed session. Sign in to EA again.", retryFailure)
                }
            }

        progress.report(-1f, "Asking EA for the game files")
        val offer = requestForInstall { token ->
            EaApi.offers(token, listOf(game.offerId)).firstOrNull { it.offerId == game.offerId }
        }
        ensureActive()
        val url = requestForInstall { EaApi.downloadUrl(it, game.offerId) }
        ensureActive()
        checkAccount()
        val row = existing ?: run {
            val installRoot = root.canonicalFile
            check(installRoot.isDirectory || installRoot.mkdirs() || installRoot.isDirectory) {
                "The EA games folder could not be created"
            }
            val folder = StoreFiles.reserveFolder(installRoot, game.title, "ea-${StoreFiles.idPart(gameId)}").canonicalFile
            check(folder.parentFile == installRoot) { "The EA install folder is outside its store folder" }
            val made = EaInstall(gameId, game.offerId, game.title, game.artUrl, installRoot.path, folder.path)
            val proof = File(folder, EaInstalls.PROOF)
            val marker = File(folder, StoreInstallJob.IN_PROGRESS_MARKER)
            try {
                AtomicWrite.text(proof, gameId)
                AtomicWrite.text(marker, gameId)
                EaInstalls.put(context, made)
            } catch (failure: Exception) {
                // Setup has not started the download. Leave unrelated files alone if the folder changed.
                runCatching {
                    if (folder.canonicalFile == folder) {
                        for (file in listOf(marker, proof)) {
                            if (file.isFile && file.readText() == gameId) file.delete()
                        }
                        folder.delete()
                    }
                }
                throw failure
            }
            made
        }
        val installedBytes = EaInstaller.download(context, row, url, progress)
        val folder = EaInstalls.ownedFolder(row)
        val manifest = EaManifest.read(folder)
        val launcher = manifest?.launcher()
        val manifestExe = launcher?.path?.let { EaPaths.relativeOnDisk(folder, EaPaths.relative(it)) }
        val exe = manifestExe
            ?: offer?.executePathOverride?.let { EaPaths.relativeOnDisk(folder, EaPaths.relative(it)) }.orEmpty()
        val launcherArgs = launcher?.parameters?.takeIf { manifestExe != null || exe.isBlank() }
        val registry = JSONArray()
        listOfNotNull(offer?.installCheckOverride, offer?.executePathOverride, launcher?.path).mapNotNull(EaPaths::registered)
            .distinctBy { it.key.lowercase() + "|" + it.value.lowercase() }
            .forEach { registry.put(JSONArray().put(it.key).put(it.value)) }
        val completed = row.copy(
            offerId = game.offerId,
            complete = true, everInstalled = true, version = offer?.gameVersion?.ifBlank { null } ?: manifest?.version.orEmpty(),
            sizeBytes = installedBytes, executable = exe,
            arguments = EaPaths.splitArgs(listOfNotNull(offer?.executeParameters, launcherArgs).filter { it.isNotBlank() }.joinToString(" ")),
            extra = mapOf("contentId" to gameId, "multiplayerId" to offer?.multiplayerId.orEmpty(),
                "masterTitleId" to offer?.masterTitleId.orEmpty(), "touchup" to manifest?.touchupPath.orEmpty(),
                "touchupArgs" to manifest?.touchupParameters.orEmpty(), "contentIds" to manifest?.contentIds.orEmpty().joinToString(","),
                "locale" to (offer?.locales?.firstOrNull { it == "en_US" } ?: offer?.locales?.firstOrNull() ?: "en_US"),
                "registry" to registry.toString(), "displayName" to (manifest?.title("en_US") ?: game.title)),
        )
        ensureActive()
        checkAccount()
        EaInstalls.put(context, completed)
        // Keep the scanner out until the completed install record is durable.
        clearProgressMarker(folder, gameId)
        progress.report(1f, "Installed ${game.title}")
        "Installed ${game.title}"
        }
    }

    override suspend fun discardPartial(context: Context, gameId: String) = withContext(Dispatchers.IO) {
        installLock(gameId).withLock {
        val row = EaInstalls.read(context).firstOrNull { it.id == gameId } ?: return@withContext
        if (!row.everInstalled) { EaInstalls.discardPartial(row); EaInstalls.remove(context, gameId) }
        }
    }

    override suspend fun uninstall(context: Context, gameId: String): Result<Unit> = withContext(Dispatchers.IO) {
        installLock(gameId).withLock {
        runCatchingCancellable {
            val row = EaInstalls.read(context).firstOrNull { it.id == gameId } ?: error("OniiDroid has no EA install for this game")
            EaInstalls.delete(row)
            EaInstalls.remove(context, gameId)
        }
        }
    }

    override suspend fun launch(context: Context, gameId: String): StoreLaunch? = withContext(Dispatchers.IO) {
        val row = EaInstalls.read(context).firstOrNull { it.id == gameId } ?: return@withContext null
        check(row.complete) { "This EA install is incomplete. Finish installing the game before playing." }
        withCompletedFolder(context, row) { folder ->
            if (row.executable.isBlank()) return@withCompletedFolder null // the runtime's executable picker handles this
            val executable = EaPaths.find(folder, row.executable)?.takeIf { it.isFile }
                ?: error("The game program recorded by EA is missing. Reinstall the game to restore it.")
            StoreLaunch(executable, executable.parentFile ?: folder, row.arguments)
        }
    }

    override fun changeStamp(context: Context): Long = StoreFiles.stamp(listOf(authFile(context), libraryFile(context), EaInstalls.file(context)))

    /** One game of the account: its content id (the EA app's own), title and art. */
    internal data class Game(val id: String, val title: String, val artUrl: String?, val offerId: String = "")

    class SignedOut : IllegalStateException("Sign in to the EA app again")

    private fun graphql(token: String, query: String, variables: JSONObject): String {
        val body = JSONObject().put("query", query).put("variables", variables).toString()
        val request = Request.Builder().url(API)
            .header("Authorization", "Bearer $token")
            .header("AuthToken", token)
            .header("X-AuthToken", token)
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        return StoreHttp.http.newCall(request).execute().use { response ->
            if (response.code == 401 || response.code == 403) throw SignedOut()
            check(response.isSuccessful) { "EA did not answer (HTTP ${response.code})" }
            response.body?.string().orEmpty()
        }
    }

    internal companion object {
        private const val TAG = "EAStore"
        private const val EA_ENGINE_UNAVAILABLE = "The EA store engine is not available in this build"
        private const val MAX_LIBRARY_PAGES = 200
        private const val API = "https://service-aggregation-layer.juno.ea.com/graphql"

        private const val ENTITLEMENTS = "query getEntitlements(${'$'}limit: Int, ${'$'}next: String) { me { ownedGameProducts(locale: \"DEFAULT\", " +
            "entitlementEnabled: true, storefronts: [EA], type: [DIGITAL_FULL_GAME, PACKAGED_FULL_GAME], platforms: [PC], " +
            "paging: {limit: ${'$'}limit, next: ${'$'}next}) { next, items { originOfferId product { baseItem { gameType } } } } } }"

        private const val OFFERS = "query getOffers(${'$'}offerIds: [String!]!) { legacyOffers(offerIds: ${'$'}offerIds, locale: \"DEFAULT\") " +
            "{ offerId: id contentId } gameProducts(offerIds: ${'$'}offerIds, locale: \"DEFAULT\") { items { id originOfferId gameSlug " +
            "baseItem { keyArt { largestImage { path } } packArt { largestImage { path } } title } } } }"

        /** Only the EA desktop client's local success page completes this sign-in, never a remote lookalike. */
        fun isReturnPage(address: String): Boolean =
            address.substringBefore('?').substringBefore('#') in setOf(EaAuth.REDIRECT, "qrc:/html/login_successful.html")

        internal fun callbackSecret(address: String, expectedState: String): String? {
            if (!isReturnPage(address)) return null
            val state = EaAuth.redirectValue(address, "state") ?: return null
            if (state != expectedState) return null
            val code = EaAuth.redirectValue(address, "code")?.takeIf { it.isNotBlank() } ?: return null
            return JSONObject().put("code", code).put("state", state).toString()
        }

        /**
         * One page of `ownedGameProducts`: the offer ids of its base games, and the cursor of the next page (null at the
         * end). A GraphQL error answer fails the sync with EA's message. Pure.
         */
        fun entitlementsOf(json: String): Pair<List<String>, String?> {
            val root = JSONObject(json)
            root.optJSONArray("errors")?.let { errors -> error("EA: ${errors.optJSONObject(0)?.optString("message") ?: "an error"}") }
            val owned = root.optJSONObject("data")?.optJSONObject("me")?.optJSONObject("ownedGameProducts")
                ?: error("EA did not return your library. Try refreshing again.")
            val items = owned.optJSONArray("items") ?: error("EA returned an incomplete library page. Try refreshing again.")
            val offers = (0 until items.length()).mapNotNull { i ->
                val item = items.optJSONObject(i) ?: return@mapNotNull null
                val type = item.optJSONObject("product")?.optJSONObject("baseItem")?.optString("gameType", "")
                item.optString("originOfferId", "").takeIf { it.isNotBlank() && type == "BASE_GAME" }
            }
            return offers to owned.optString("next", "").takeIf { it.isNotBlank() && it != "null" }
        }

        /** The games of a `getOffers` answer: each product with its content id (from `legacyOffers`), title and art. Pure. */
        fun productsOf(json: String): List<Game> {
            val root = JSONObject(json)
            root.optJSONArray("errors")?.let { errors -> error("EA: ${errors.optJSONObject(0)?.optString("message") ?: "an error"}") }
            val data = root.optJSONObject("data") ?: error("EA did not return game details. Try refreshing again.")
            val legacy = data.optJSONArray("legacyOffers") ?: JSONArray()
            val contentIds = (0 until legacy.length()).mapNotNull { legacy.optJSONObject(it) }
                .associate { it.optString("offerId", "") to it.optString("contentId", "") }
            val items = data.optJSONObject("gameProducts")?.optJSONArray("items")
                ?: error("EA returned incomplete game details. Try refreshing again.")
            return (0 until items.length()).mapNotNull { i ->
                val item = items.optJSONObject(i) ?: return@mapNotNull null
                val base = item.optJSONObject("baseItem") ?: return@mapNotNull null
                val title = base.optString("title", "").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val offer = item.optString("originOfferId", "").ifBlank { item.optString("id", "") }
                val id = contentIds[offer]?.takeIf { it.isNotBlank() } ?: offer.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                fun art(key: String) = base.optJSONObject(key)?.optJSONObject("largestImage")?.optString("path", "")?.takeIf { it.startsWith("https://") }
                Game(id, title, art("packArt") ?: art("keyArt"), offer)
            }
        }

        fun encode(games: List<Game>): String =
            JSONArray(games.map { JSONObject().put("id", it.id).put("title", it.title).put("art", it.artUrl ?: "").put("offer", it.offerId) }).toString()

        fun decode(text: String): List<Game> = runCatching {
            val array = JSONArray(text)
            (0 until array.length()).map { i -> array.getJSONObject(i).let { Game(it.getString("id"), it.getString("title"), it.optString("art", "").ifBlank { null }, it.optString("offer", "")) } }
        }.getOrDefault(emptyList())
    }
}
