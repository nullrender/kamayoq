package app.kamayoq.android

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AboutLicensesTest {

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()

    private fun assetText(path: String): String =
        app.assets.open(path).use { it.readBytes().toString(Charsets.UTF_8) }

    private fun Map<String, LicenseNotice>.requireNotice(name: String): LicenseNotice {
        val found = this[name]
        assertTrue("Falta a licença de $name", found != null)
        return found!!
    }

    @Test
    fun `dado a lista de licenças do Sobre, então todo arquivo listado existe nos assets do APK e tem texto`() {
        val notices = AboutInfo.licenses
        assertTrue("A lista de licenças do Sobre está vazia", notices.isNotEmpty())
        assertEquals(
            "Há nomes repetidos na lista de licenças",
            notices.size,
            notices.map { it.name }.toSet().size,
        )
        for (notice in notices) {
            assertTrue("Nome em branco em $notice", notice.name.isNotBlank())
            assertTrue("Licença em branco em ${notice.name}", notice.license.isNotBlank())
            assertTrue("Caminho de asset em branco em ${notice.name}", notice.assetPath.isNotBlank())
            val body = assetText(notice.assetPath)
            assertTrue("${notice.name} (${notice.assetPath}) está vazio", body.isNotBlank())
        }
    }

    @Test
    fun `dado o que vai no APK, então o Sobre lista o app em GPL, as seis famílias de letras em OFL, o foliate-js em MIT e as bibliotecas do Gradle`() {
        val byName = AboutInfo.licenses.associateBy { it.name }

        val kamayoq = byName.requireNotice("Kamayoq")
        assertEquals(AboutInfo.APP_LICENSE_SPDX, kamayoq.license)
        val gplText = assetText(kamayoq.assetPath)
        assertTrue("O texto da licença do Kamayoq não traz a GPLv3", gplText.contains("GNU GENERAL PUBLIC LICENSE"))
        assertTrue("O texto da licença do Kamayoq não traz a versão 3", gplText.contains("Version 3"))

        for (font in ReadingFont.entries) {
            val notice = byName.requireNotice(font.family)
            assertEquals(font.license, notice.assetPath)
            assertTrue(
                "${font.family} não traz a OFL 1.1",
                assetText(notice.assetPath).contains("SIL Open Font License, Version 1.1"),
            )
        }

        val interfaceFonts = mapOf(
            "Bricolage Grotesque" to "licenses/fonts/bricolage-grotesque-OFL.txt",
            "Figtree" to "licenses/fonts/figtree-OFL.txt",
        )
        for ((family, expectedPath) in interfaceFonts) {
            val notice = byName.requireNotice(family)
            assertEquals(expectedPath, notice.assetPath)
            assertTrue(
                "$family não traz a OFL 1.1",
                assetText(notice.assetPath).contains("SIL Open Font License, Version 1.1"),
            )
        }

        val foliate = byName.requireNotice("foliate-js")
        assertEquals("MIT", foliate.license)
        val mitText = assetText(foliate.assetPath)
        assertTrue("foliate-js não traz a MIT License", mitText.contains("MIT License"))
        assertTrue("foliate-js não traz o aviso de copyright", mitText.contains("John Factotum"))

        val gradleLibraries = listOf(
            "Jetpack Compose",
            "AndroidX Activity",
            "AndroidX WebKit",
            "SQLDelight",
            "kotlinx.serialization",
            "OkHttp",
            "Kotlin",
        )
        for (library in gradleLibraries) {
            val notice = byName.requireNotice(library)
            assertEquals("Apache-2.0", notice.license)
            val apacheText = assetText(notice.assetPath)
            assertTrue(
                "$library não traz a Apache License 2.0",
                apacheText.contains("Apache License") && apacheText.contains("Version 2.0"),
            )
        }
    }

    @Test
    fun `dado o que vai no APK de release, então o Sobre lista também as demais famílias em Apache 2`() {
        val byName = AboutInfo.licenses.associateBy { it.name }
        val additionalApacheFamilies = listOf(
            "AndroidX Annotation",
            "AndroidX Arch Core",
            "AndroidX Autofill",
            "AndroidX Collection",
            "AndroidX Concurrent",
            "AndroidX Core",
            "AndroidX CustomView",
            "AndroidX Emoji2",
            "AndroidX Graphics",
            "AndroidX Interpolator",
            "AndroidX NavigationEvent",
            "AndroidX ProfileInstaller",
            "AndroidX SavedState",
            "AndroidX SQLite",
            "AndroidX Startup",
            "AndroidX Tracing",
            "AndroidX VersionedParcelable",
            "AndroidX Window",
            "Guava ListenableFuture",
            "JSpecify",
            "JetBrains Java Annotations",
        )
        val missing = additionalApacheFamilies.filterNot { it in byName }
        assertTrue("Faltam famílias Apache-2.0 no Sobre: $missing", missing.isEmpty())

        for (family in additionalApacheFamilies) {
            val notice = byName.requireNotice(family)
            assertEquals("Apache-2.0", notice.license)
            assertEquals("licenses/apache-2.0.txt", notice.assetPath)
            val apacheText = assetText(notice.assetPath)
            assertTrue(
                "$family não traz a Apache License 2.0",
                apacheText.contains("Apache License") && apacheText.contains("Version 2.0"),
            )
        }
    }

    @Test
    fun `dado a Public Suffix List embutida no OkHttp, então o Sobre a lista em MPL 2 com o arquivo da licença e o endereço da lista`() {
        val byName = AboutInfo.licenses.associateBy { it.name }
        val psl = byName.requireNotice("Public Suffix List (in OkHttp)")
        assertEquals("MPL-2.0", psl.license)
        assertEquals("licenses/mpl-2.0.txt", psl.assetPath)
        assertEquals("https://publicsuffix.org/list/", psl.sourceUrl)
        val mplText = assetText(psl.assetPath)
        assertTrue(
            "Public Suffix List não traz a Mozilla Public License 2.0",
            mplText.contains("Mozilla Public License") && mplText.contains("Version 2.0"),
        )
    }
}
