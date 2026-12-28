package dev.droidtop.shell.gamepad

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import dev.droidtop.library.LibraryEntry
import dev.droidtop.library.stores.StoreGame
import dev.droidtop.library.stores.StoreLibraries
import dev.droidtop.library.stores.StoreLibrary
import dev.droidtop.library.stores.StoreProgress
import dev.droidtop.library.stores.StoreSignIn
import dev.droidtop.library.stores.StoreSignInKind
import dev.droidtop.pluginhost.GrantState
import dev.droidtop.pluginhost.AddKeyOutcome
import dev.droidtop.pluginhost.AndroidPermissions
import dev.droidtop.pluginhost.PLUGIN_MANIFEST_CONTRACT_VERSION
import dev.droidtop.pluginhost.PluginBundleInstaller
import dev.droidtop.pluginhost.PluginGrants
import dev.droidtop.pluginhost.PluginInstallResult
import dev.droidtop.pluginhost.PluginManifest
import dev.droidtop.pluginhost.PluginStore
import dev.droidtop.pluginhost.PluginTrustState
import dev.droidtop.pluginhost.UserOriginKeys
import dev.droidtop.shared.trust.ChainSignature
import dev.droidtop.testpki.TestPki
import java.io.File
import java.util.Base64
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.json.JSONArray
import org.json.JSONObject

/** Only Robolectric's disposable WalkApplication can create these records. No installed application, code or credential. */
internal object AndroidScreenWalkFixtures {
    const val pluginId = "org.example.fixtureplugin"
    const val pluginLabel = "Fixture plugin"
    const val storeId = "fixture-store"
    const val storeLabel = "Fixture store"
    const val accountName = "Fixture account"
    private const val origin = "fixturepreview"

    private fun requireFixture(context: Context) = check(context.applicationContext is WalkApplication)

    fun installPlugin(context: Context) {
        requireFixture(context)
        check(PluginStore.installed(context).none { it.manifest.id == pluginId })
        val key = TestPki.ec()
        val encoded = Base64.getEncoder().encodeToString(key.public.encoded)
        val trusted = UserOriginKeys.add(UserOriginKeys.storeFile(context), origin, encoded, source = null)
        check(trusted is AddKeyOutcome.Added || trusted is AddKeyOutcome.AlreadyTrustedSameKey)
        val certificate = TestPki.cert("Fixture publisher", key.public).eku(TestPki.PLUGIN)
            .uri(ChainSignature.ORIGIN_URN + origin).selfSigned(key.private).build()
        // No payload and no actual app. The genuine installer verifies the synthetic signature and declarations.
        val manifest = JSONObject().put("id",pluginId).put("origin",origin).put("label",pluginLabel)
            .put("version","1.0.0").put("kind","app_interface").put("contractVersion",PLUGIN_MANIFEST_CONTRACT_VERSION)
            .put("app",JSONObject().put("package",pluginId).put("service","$pluginId.FixtureService"))
            .put("payload",JSONArray()).put("capabilities",JSONArray(listOf("app_status")))
            .put("permissions",JSONArray(listOf(
                JSONObject().put("id","net.sockets").put("reason","Fixture declaration to inspect").put("required",true),
                JSONObject().put("id","files.shared.write").put("reason","Fixture declaration to inspect").put("required",false),
            ))).toString().toByteArray()
        val parsed = requireNotNull(PluginManifest.fromJson(JSONObject(manifest.decodeToString())))
        check(parsed.structuralProblems().isEmpty()) { parsed.structuralProblems().joinToString() }
        val jws = TestPki.detached(ChainSignature.Purpose.PLUGIN.typ, listOf(certificate), key.private, manifest).toByteArray()
        val bundle = File(context.cacheDir,"fixture.droidplugin.tar.xz")
        TarArchiveOutputStream(XZCompressorOutputStream(bundle.outputStream())).use { tar ->
            fun put(name:String, bytes:ByteArray) {
                val entry=TarArchiveEntry(name); entry.size=bytes.size.toLong(); tar.putArchiveEntry(entry); tar.write(bytes); tar.closeArchiveEntry()
            }
            put("manifest.json",manifest); put("manifest.jws",jws)
        }
        val result = PluginBundleInstaller.install(bundle,PluginStore.root(context),mapOf(origin to encoded),
            hostPermissions = AndroidPermissions.heldBy(context))
        check(result is PluginInstallResult.Installed) { "Synthetic plugin package refused: $result" }
        // The real approval path initializes only denied/ask-first permissions. Disable the missing app fixture.
        PluginStore.setApproval(context,pluginId,approved=true,grantRoot=false,ticked=emptySet())
        PluginStore.setEnabled(context,pluginId,false)
        val actual = grants(context)
        check(actual["net.sockets"] == GrantState.ASK && actual["files.shared.write"] == GrantState.DENIED)
        check(actual.values.none { it == GrantState.GRANTED })
        check(PluginStore.installed(context).single { it.manifest.id == pluginId }.let { it.trust == PluginTrustState.APPROVED && !it.enabled && !it.rootApproved })
        bundle.delete()
    }

    fun grants(context: Context): Map<String, GrantState> {
        requireFixture(context)
        return PluginGrants.forContext(context).read(pluginId).states
    }

    fun registerStore(context: Context) {
        requireFixture(context)
        check(StoreLibraries.byId(storeId) == null)
        StoreLibraries.register(object : StoreLibrary {
            override val id = storeId
            override val label = storeLabel
            override val signInKind = StoreSignInKind.ACCOUNT
            override fun signedIn(context: Context) = true
            override fun accountName(context: Context) = AndroidScreenWalkFixtures.accountName
            override fun signIn(context: Context): StoreSignIn = error("No sign-in in fixture")
            override suspend fun completeSignIn(context: Context, secret: String): Result<String?> = Result.failure(IllegalStateException("No credentials"))
            override suspend fun signOut(context: Context): Result<Unit> = Result.failure(IllegalStateException("Read-only fixture"))
            override suspend fun sync(context: Context): Result<Int> = Result.failure(IllegalStateException("No network in fixture"))
            override suspend fun games(context: Context): List<StoreGame> = emptyList()
            override suspend fun install(context: Context, gameId: String, root: File, progress: StoreProgress): String = error("No downloads in fixture")
            override suspend fun uninstall(context: Context, gameId: String): Result<Unit> = Result.failure(IllegalStateException("No games"))
            override fun changeStamp(context: Context) = 0L
        })
    }

    /** Simple original geometric test cards: no downloaded, generated-media or real game artwork. */
    fun artwork(context: Context, entries: List<LibraryEntry>): List<LibraryEntry> {
        requireFixture(context)
        val colors = listOf(0xff254762.toInt(),0xff4c293e.toInt(),0xff214b42.toInt(),0xff623b29.toInt())
        fun art(index:Int,width:Int,height:Int,kind:String):String {
            val bitmap = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
            val canvas=Canvas(bitmap); val paint=Paint(Paint.ANTI_ALIAS_FLAG)
            canvas.drawColor(colors[index%colors.size]); paint.color=0xffe2cb93.toInt()
            canvas.drawCircle(width*.65f,height*.28f,minOf(width,height)*.14f,paint)
            paint.color=0xff172c38.toInt()
            val mountains=Path().apply { moveTo(0f,height*.75f);lineTo(width*.25f,height*.46f);lineTo(width*.48f,height*.73f);lineTo(width*.8f,height*.52f);lineTo(width.toFloat(),height*.74f);lineTo(width.toFloat(),height.toFloat());lineTo(0f,height.toFloat());close() }
            canvas.drawPath(mountains,paint)
            val file=File(context.cacheDir,"fixture-$index-$kind.png")
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) };bitmap.recycle()
            return file.absolutePath
        }
        return entries.mapIndexed { index, entry -> entry.copy(artworkUri=art(index,240,360,"cover"),heroUri=art(index,576,324,"hero")) }
    }

    fun cleanup(context: Context) {
        requireFixture(context)
        StoreLibraries.unregister(storeId)
        // Robolectric discards this test application’s filesystem, including the signed fixture and local test key.
        // Do not run the real uninstall lifecycle (which can notify paired devices).
    }
}
