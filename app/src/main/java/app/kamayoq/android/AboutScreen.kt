package app.kamayoq.android

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "Kamayoq"
private val PARAGRAPH_BREAK = Regex("""\r?\n\s*\r?\n""")

/**
 * A license shown on the About screen: [name] identifies the app, font or library, [license] is
 * its short identifier (such as GPL-3.0-or-later, OFL-1.1, MIT, MPL-2.0 or Apache-2.0),
 * [assetPath] points to the full license text bundled inside the APK's assets, and [sourceUrl]
 * optionally tells where to obtain the covered source (for licenses such as MPL-2.0 §3.2(a)
 * without altering the license text itself).
 */
internal data class LicenseNotice(
    val name: String,
    val license: String,
    val assetPath: String,
    val sourceUrl: String? = null,
)

/** Static information shown on the About screen: source repository and bundled licenses. */
internal object AboutInfo {
    const val SOURCE_URL = "https://github.com/nullrender/kamayoq"
    const val APP_LICENSE_SPDX = "GPL-3.0-or-later"
    private const val APACHE_2_ASSET = "licenses/apache-2.0.txt"

    /** Every license bundled in the APK, starting with the app's own GPL-3.0-or-later license. */
    val licenses: List<LicenseNotice> = buildList {
        add(LicenseNotice("Kamayoq", APP_LICENSE_SPDX, "licenses/gpl-3.0.txt"))
        for (font in ReadingFont.entries) {
            add(LicenseNotice(font.family, "OFL-1.1", font.license))
        }
        add(LicenseNotice("Bricolage Grotesque", "OFL-1.1", "licenses/fonts/bricolage-grotesque-OFL.txt"))
        add(LicenseNotice("Figtree", "OFL-1.1", "licenses/fonts/figtree-OFL.txt"))
        add(LicenseNotice("foliate-js", "MIT", "reader/foliate-js/LICENSE"))
        for (library in listOf(
            "Jetpack Compose",
            "AndroidX Activity",
            "AndroidX Lifecycle",
            "AndroidX WebKit",
            "SQLDelight",
            "kotlinx.serialization",
            "kotlinx.coroutines",
            "OkHttp",
            "Okio",
            "Kotlin",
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
        )) {
            add(LicenseNotice(library, "Apache-2.0", APACHE_2_ASSET))
        }
        add(
            LicenseNotice(
                name = "Public Suffix List (in OkHttp)",
                license = "MPL-2.0",
                assetPath = "licenses/mpl-2.0.txt",
                sourceUrl = "https://publicsuffix.org/list/",
            ),
        )
    }
}

private sealed interface LicenseBody {
    data object Loading : LicenseBody
    data class Loaded(val paragraphs: List<String>) : LicenseBody
    data object Failed : LicenseBody
}

@Composable
private fun defaultLicenseLoader(): suspend (String) -> String? {
    val assets = LocalContext.current.applicationContext.assets
    return remember(assets) {
        { path ->
            withContext(Dispatchers.IO) {
                try {
                    assets.open(path).use { it.readBytes().toString(Charsets.UTF_8) }
                } catch (e: IOException) {
                    Log.e(TAG, "Reading license asset $path failed", e)
                    null
                }
            }
        }
    }
}

/**
 * Shows the app version, source code link, app license and third-party licenses. Tapping any
 * license displays its full text inside the app, and Back returns one level at a time.
 */
@Composable
internal fun AboutScreen(
    versionName: String,
    licenses: List<LicenseNotice> = AboutInfo.licenses,
    loadLicense: suspend (String) -> String? = defaultLicenseLoader(),
    onBack: () -> Unit,
) {
    // Keyed by unique notice name rather than assetPath: several libraries share Apache-2.0, so
    // recreating the screen keeps the exact item opened.
    var openLicenseName by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val openLicense = openLicenseName?.let { name -> licenses.firstOrNull { it.name == name } }

    if (openLicense != null) {
        BackHandler { openLicenseName = null }
        LicenseTextScreen(
            notice = openLicense,
            loadLicense = loadLicense,
            onBack = { openLicenseName = null },
        )
        return
    }

    val context = LocalContext.current
    val openInBrowser = stringResource(R.string.about_open_in_browser)
    val (appLicenses, thirdPartyLicenses) = remember(licenses) {
        licenses.partition { it.name == "Kamayoq" }
    }

    Screen(title = stringResource(R.string.settings_about), onBack = onBack) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        ) {
            item(key = "version") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(stringResource(R.string.about_version), style = MaterialTheme.typography.titleMedium)
                    Text(
                        versionName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item(key = "source") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(
                            role = Role.Button,
                            onClickLabel = openInBrowser,
                            onClick = {
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AboutInfo.SOURCE_URL)))
                                } catch (_: ActivityNotFoundException) {
                                    Toast.makeText(context, R.string.reader_link_no_browser, Toast.LENGTH_LONG).show()
                                }
                            },
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.about_source_code), style = MaterialTheme.typography.titleMedium)
                        Text(
                            AboutInfo.SOURCE_URL,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Icon(
                        KamayoqIcons.chevron,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (appLicenses.isNotEmpty()) {
                item(key = "app-license-heading") {
                    SectionHeading(stringResource(R.string.about_license_heading))
                }
                items(appLicenses, key = { "app-${it.name}" }) { notice ->
                    LicenseRow(notice = notice, onClick = { openLicenseName = notice.name })
                }
            }
            if (thirdPartyLicenses.isNotEmpty()) {
                item(key = "third-party-heading") {
                    SectionHeading(stringResource(R.string.about_third_party_licenses))
                }
                items(thirdPartyLicenses, key = { "third-${it.name}" }) { notice ->
                    LicenseRow(notice = notice, onClick = { openLicenseName = notice.name })
                }
            }
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Text(
            text,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .semantics { heading() },
        )
    }
}

@Composable
private fun LicenseRow(notice: LicenseNotice, onClick: () -> Unit) {
    val openLicense = stringResource(R.string.about_open_license)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = openLicense, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(notice.name, style = MaterialTheme.typography.titleMedium)
            Text(
                notice.license,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            notice.sourceUrl?.takeIf { it.isNotBlank() }?.let { url ->
                Text(
                    stringResource(R.string.about_license_source, url),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(
            KamayoqIcons.chevron,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun LicenseTextScreen(
    notice: LicenseNotice,
    loadLicense: suspend (String) -> String?,
    onBack: () -> Unit,
) {
    val currentLoader by rememberUpdatedState(loadLicense)
    val body by produceState<LicenseBody>(LicenseBody.Loading, notice.assetPath) {
        val raw = currentLoader(notice.assetPath)
        value = if (raw.isNullOrBlank()) {
            LicenseBody.Failed
        } else {
            // Split into paragraphs so long texts like GPLv3 stay fast to lay out and navigable
            // paragraph by paragraph with TalkBack.
            val paragraphs = raw.trim().split(PARAGRAPH_BREAK).map { it.trimEnd() }.filter { it.isNotEmpty() }
            if (paragraphs.isEmpty()) LicenseBody.Failed else LicenseBody.Loaded(paragraphs)
        }
    }

    Screen(title = notice.name, onBack = onBack) {
        Text(
            notice.license,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        when (val current = body) {
            LicenseBody.Loading -> Unit
            LicenseBody.Failed -> Text(
                stringResource(R.string.about_license_load_failed),
                modifier = Modifier.padding(16.dp).announced(),
                style = MaterialTheme.typography.bodyMedium,
            )
            is LicenseBody.Loaded -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                itemsIndexed(current.paragraphs, key = { index, _ -> index }) { _, paragraph ->
                    Text(paragraph, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
