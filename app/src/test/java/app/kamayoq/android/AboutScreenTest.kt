package app.kamayoq.android

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AboutScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<KamayoqApp>()

    private val sampleLicenses = listOf(
        LicenseNotice("Kamayoq", AboutInfo.APP_LICENSE_SPDX, "licenses/gpl-3.0.txt"),
        LicenseNotice("Literata", "OFL-1.1", ReadingFont.LITERATA.license),
        LicenseNotice("foliate-js", "MIT", "reader/foliate-js/LICENSE"),
    )

    private fun waitFor(text: String, substring: Boolean = false) =
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().isNotEmpty()
        }

    private fun openSettings() {
        val matcher = hasText(app.getString(R.string.nav_settings)) and isSelectable()
        compose.waitUntil(30_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(matcher).performClick()
        waitFor(app.getString(R.string.settings_title))
    }

    private fun pressBack() =
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun scrollTo(matcher: SemanticsMatcher) {
        if (compose.onAllNodes(matcher).fetchSemanticsNodes().isEmpty()) {
            val lists = compose.onAllNodes(hasScrollToIndexAction())
            if (lists.fetchSemanticsNodes().isNotEmpty()) {
                lists[0].performScrollToNode(matcher)
            }
        }
        if (compose.onAllNodes(matcher and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNode(matcher).performScrollTo()
        }
    }

    @Test
    fun `dado os Ajustes, quando toco em Sobre, então o retorno onOpenAbout é chamado e o alvo tem ao menos 44 dp`() {
        var opened = false
        compose.setContent {
            KamayoqTheme {
                SettingsScreen(
                    hasFolder = false,
                    folderReadable = false,
                    backingUp = false,
                    backupResult = null,
                    backupPlace = "",
                    onChooseFolder = {},
                    onOpenKavita = {},
                    onBackUp = {},
                    onOpenAbout = { opened = true },
                )
            }
        }

        val about = hasText(app.getString(R.string.settings_about)) and hasClickAction()
        scrollTo(about)
        compose.onNode(about).assertHeightIsAtLeast(44.dp).performClick()

        assertTrue(opened)
    }

    @Test
    fun `dado a tela Sobre, então mostra a versão, o link do código, a licença do app e a lista de licenças com alvos e rótulos acessíveis`() {
        compose.setContent {
            KamayoqTheme {
                AboutScreen(
                    versionName = "0.1.0-r934",
                    licenses = sampleLicenses,
                    onBack = {},
                )
            }
        }

        compose.onNodeWithText(app.getString(R.string.settings_about)).assertExists()
        compose.onNodeWithText("0.1.0-r934", substring = true).assertExists()

        val sourceLink = hasText(AboutInfo.SOURCE_URL, substring = true) and hasClickAction()
        scrollTo(sourceLink)
        compose.onNode(sourceLink).assertHeightIsAtLeast(44.dp)
        assertEquals(
            app.getString(R.string.about_open_in_browser),
            compose.onNode(sourceLink).fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick)?.label,
        )

        val appLicense = hasText("Kamayoq") and hasText(AboutInfo.APP_LICENSE_SPDX, substring = true) and hasClickAction()
        scrollTo(appLicense)
        compose.onNode(appLicense).assertHeightIsAtLeast(44.dp)
        assertEquals(
            app.getString(R.string.about_open_license),
            compose.onNode(appLicense).fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick)?.label,
        )

        for (name in listOf("Literata", "foliate-js")) {
            val item = hasText(name) and hasClickAction()
            scrollTo(item)
            compose.onNode(item).assertHeightIsAtLeast(44.dp)
        }
    }

    @Test
    fun `dado a tela Sobre, quando toco no link do código, então abre o repositório direto no navegador`() {
        compose.setContent {
            KamayoqTheme {
                AboutScreen(
                    versionName = "0.1.0-r934",
                    licenses = sampleLicenses,
                    onBack = {},
                )
            }
        }

        val sourceLink = hasText(AboutInfo.SOURCE_URL, substring = true) and hasClickAction()
        scrollTo(sourceLink)
        compose.onNode(sourceLink).performClick()
        compose.waitForIdle()

        val started = shadowOf(compose.activity).nextStartedActivity
        assertTrue("O link do código não abriu o navegador", started != null)
        assertEquals(Intent.ACTION_VIEW, started!!.action)
        assertEquals(Uri.parse(AboutInfo.SOURCE_URL), started.data)
    }

    @Test
    fun `dado a tela Sobre, quando toco numa licença, então o texto completo aparece no app e Voltar volta para a lista sem sair do Sobre`() {
        var leftAbout = false
        val mitBody = "MIT License\n\nCopyright (c) 2022 John Factotum\n\nPermission is hereby granted."
        val oflBody = "Copyright 2017 The Literata Project Authors\n\nSIL Open Font License, Version 1.1"
        compose.setContent {
            KamayoqTheme {
                AboutScreen(
                    versionName = "0.1.0-r934",
                    licenses = sampleLicenses,
                    loadLicense = { path ->
                        when (path) {
                            "reader/foliate-js/LICENSE" -> mitBody
                            ReadingFont.LITERATA.license -> oflBody
                            else -> null
                        }
                    },
                    onBack = { leftAbout = true },
                )
            }
        }

        val foliate = hasText("foliate-js") and hasClickAction()
        scrollTo(foliate)
        compose.onNode(foliate).performClick()
        waitFor("Copyright (c) 2022 John Factotum", substring = true)
        compose.onNodeWithText("0.1.0-r934", substring = true).assertDoesNotExist()

        // System Back returns from the license text to the About screen, keeping About open.
        pressBack()
        waitFor("0.1.0-r934", substring = true)
        compose.onNodeWithText("Copyright (c) 2022 John Factotum", substring = true).assertDoesNotExist()
        assertFalse(leftAbout)

        // The top Back button inside a license also returns to the About list.
        val literata = hasText("Literata") and hasClickAction()
        scrollTo(literata)
        compose.onNode(literata).performClick()
        waitFor("SIL Open Font License, Version 1.1", substring = true)
        compose.onNodeWithText(app.getString(R.string.back)).performClick()
        waitFor("0.1.0-r934", substring = true)
        assertFalse(leftAbout)

        // Back on the About screen itself returns to Settings.
        compose.onNodeWithText(app.getString(R.string.back)).performClick()
        assertTrue(leftAbout)
    }

    @Test
    fun `dado uma licença aberta no Sobre, quando a tela é recriada, então o texto da licença continua aberto`() {
        val mitBody = "MIT License\n\nCopyright (c) 2022 John Factotum"
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            KamayoqTheme {
                AboutScreen(
                    versionName = "0.1.0-r934",
                    licenses = sampleLicenses,
                    loadLicense = { path -> if (path == "reader/foliate-js/LICENSE") mitBody else null },
                    onBack = {},
                )
            }
        }

        val foliate = hasText("foliate-js") and hasClickAction()
        scrollTo(foliate)
        compose.onNode(foliate).performClick()
        waitFor("Copyright (c) 2022 John Factotum", substring = true)

        restoration.emulateSavedInstanceStateRestore()

        waitFor("Copyright (c) 2022 John Factotum", substring = true)
    }

    @Test
    fun `dado o app em Ajustes, quando abro Sobre, leio a licença da Literata e aperto Voltar duas vezes, então volto aos Ajustes`() {
        val folder = FolderInMemory(app, listOf("Sakamoto Days"))
        compose.setContent {
            LibraryApp(app.store, folder, app.opening, app.backups, app.kavita, app.kavitaSync, "test-device", app.restores)
        }
        openSettings()

        val about = hasText(app.getString(R.string.settings_about)) and hasClickAction()
        scrollTo(about)
        compose.onNode(about).performClick()

        val version = appVersion(app)
        waitFor(version, substring = true)
        compose.onAllNodes(hasText(app.getString(R.string.nav_settings)) and isSelectable()).assertCountEquals(0)
        compose.onNodeWithText(AboutInfo.SOURCE_URL, substring = true).assertExists()

        val literata = hasText("Literata") and hasClickAction()
        scrollTo(literata)
        compose.onNode(literata).performClick()
        waitFor("SIL Open Font License, Version 1.1", substring = true)

        pressBack()
        waitFor(version, substring = true)

        pressBack()
        waitFor(app.getString(R.string.settings_title))
        compose.onNode(hasText(app.getString(R.string.nav_settings)) and isSelectable()).assertIsSelected()
    }

    @Test
    fun `dado uma licença com endereço de código-fonte no Sobre, então a entrada mostra o endereço`() {
        val pslSource = "https://publicsuffix.org/list/"
        val licenses = sampleLicenses + LicenseNotice(
            name = "Public Suffix List (in OkHttp)",
            license = "MPL-2.0",
            assetPath = "licenses/mpl-2.0.txt",
            sourceUrl = pslSource,
        )
        compose.setContent {
            KamayoqTheme {
                AboutScreen(
                    versionName = "0.1.0-r934",
                    licenses = licenses,
                    onBack = {},
                )
            }
        }

        val item = hasText("Public Suffix List (in OkHttp)") and
            hasText("MPL-2.0", substring = true) and
            hasClickAction()
        scrollTo(item)
        compose.onNode(item).assertHeightIsAtLeast(44.dp)
        compose.onNodeWithText(pslSource, substring = true).assertExists()
    }
}
