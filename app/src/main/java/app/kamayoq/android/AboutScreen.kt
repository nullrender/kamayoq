package app.kamayoq.android

import androidx.compose.runtime.Composable

/**
 * A license shown on the About screen: [name] identifies the app, font or library, [license] is
 * its short identifier (such as GPL-3.0-or-later, OFL-1.1, MIT or Apache-2.0), and [assetPath]
 * points to the full license text bundled inside the APK's assets.
 */
internal data class LicenseNotice(
    val name: String,
    val license: String,
    val assetPath: String,
)

/** Static information shown on the About screen: source repository and bundled licenses. */
internal object AboutInfo {
    const val SOURCE_URL = "https://github.com/nullrender/kamayoq"
    const val APP_LICENSE_SPDX = "GPL-3.0-or-later"

    /** Every license bundled in the APK, starting with the app's own GPL-3.0-or-later license. */
    val licenses: List<LicenseNotice> = emptyList()
}

/**
 * Shows the app version, source code link, app license and third-party licenses. Tapping any
 * license displays its full text inside the app, and Back returns one level at a time.
 */
@Composable
internal fun AboutScreen(
    versionName: String,
    licenses: List<LicenseNotice> = AboutInfo.licenses,
    loadLicense: suspend (String) -> String? = { null },
    onBack: () -> Unit,
) {
    // No effect yet: implemented after the tests prove the expected behavior fails first.
}
