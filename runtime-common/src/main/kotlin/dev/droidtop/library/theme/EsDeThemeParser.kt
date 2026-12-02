package dev.droidtop.library.theme

import android.util.Xml
import java.io.File
import java.io.InputStream
import java.io.StringReader
import java.util.Locale
import org.xmlpull.v1.XmlPullParser

/** Supplies Android XML and filesystem operations to the shared ES-DE reader. */
object EsDeThemeParser {
    private val reader = EsDeThemeReader(::openThemeXml) {
        val locale = Locale.getDefault()
        locale.language to locale.country
    }

    fun parseCapabilities(capabilitiesFile: File): EsDeThemeCapabilities =
        reader.parseCapabilities(AndroidThemeFile(capabilitiesFile))

    fun parseCapabilities(input: InputStream): EsDeThemeCapabilities =
        reader.parseCapabilities(input.reader().readText())

    fun parseCapabilities(xml: String): EsDeThemeCapabilities = reader.parseCapabilities(xml)

    internal fun resolveLabels(byEntry: Map<String, Map<String, String>>): Map<String, String> =
        reader.resolveLabels(byEntry)

    fun parseVariablesFragment(fragmentFile: File): Map<String, String> =
        reader.parseVariablesFragment(AndroidThemeFile(fragmentFile))

    fun parseWithCapabilities(
        themeFile: File,
        systemTheme: String? = null,
        screenAspectRatio: Float? = null,
        deviceLocale: String? = null,
        systemFullName: String? = null,
        collectionKind: EsDeCollectionKind = EsDeCollectionKind.NONE,
        themeRootDir: File? = null,
        colorSchemeOverride: String? = null,
        variantOverride: String? = null,
        aspectRatioOverride: String? = null,
    ): EsDeTheme = reader.parseWithCapabilities(
        AndroidThemeFile(themeFile), systemTheme, screenAspectRatio, deviceLocale, systemFullName,
        collectionKind, themeRootDir?.let(::AndroidThemeFile), colorSchemeOverride, variantOverride, aspectRatioOverride,
    )

    fun parse(
        themeFile: File,
        aspectRatio: String = "16:9",
        colorScheme: String = "1",
        fontSize: String = "medium",
        variant: String? = null,
        systemTheme: String? = null,
        language: String? = null,
        systemFullName: String? = null,
        collectionKind: EsDeCollectionKind = EsDeCollectionKind.NONE,
    ): EsDeTheme = reader.parse(
        AndroidThemeFile(themeFile), aspectRatio, colorScheme, fontSize, variant, systemTheme, language, systemFullName,
        collectionKind,
    )
}

private class AndroidThemeFile(private val file: File) : EsDeThemeFile {
    override val isFile: Boolean get() = file.isFile
    override val parent: EsDeThemeFile get() = AndroidThemeFile(file.parentFile ?: File("."))
    override val path: String get() = file.path
    override fun resolve(relativePath: String): EsDeThemeFile = AndroidThemeFile(File(file, relativePath).normalize())
    override fun readText(): String = file.readText()
}

private fun openThemeXml(xml: String): EsDeXmlCursor {
    val parser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        setInput(StringReader(xml))
    }
    return object : EsDeXmlCursor {
        override val eventType: EsDeXmlEvent get() = parser.eventType.toThemeEvent()
        override val name: String get() = parser.name.orEmpty()
        override val depth: Int get() = parser.depth
        override val text: String get() = parser.text.orEmpty()
        override fun attribute(name: String): String? = parser.getAttributeValue(null, name)
        override fun next(): EsDeXmlEvent = parser.next().toThemeEvent()
    }
}

private fun Int.toThemeEvent(): EsDeXmlEvent = when (this) {
    XmlPullParser.START_TAG -> EsDeXmlEvent.START_TAG
    XmlPullParser.END_TAG -> EsDeXmlEvent.END_TAG
    XmlPullParser.TEXT -> EsDeXmlEvent.TEXT
    XmlPullParser.END_DOCUMENT -> EsDeXmlEvent.END_DOCUMENT
    else -> EsDeXmlEvent.OTHER
}
