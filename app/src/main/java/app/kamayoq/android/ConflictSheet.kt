package app.kamayoq.android

import androidx.compose.runtime.Composable
import app.kamayoq.core.progress.ConflictSide
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Formats a reading timestamp for the conflict sheet in the device's local time zone and locale. */
internal fun conflictDateText(at: Instant, zone: ZoneId = ZoneId.systemDefault()): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withZone(zone)
        .format(at)

/** One of the two positions presented in the conflict sheet. */
internal data class ConflictOption(
    val side: ConflictSide,
    val position: String,
    val date: String,
    val device: String,
    val moreRecent: Boolean = false,
    val furtherAhead: Boolean = false,
)

/**
 * Bottom sheet asking the person to choose between this device's position and Kavita's.
 * Neither side is preselected; the primary button stays disabled until one is picked.
 */
@Composable
internal fun ConflictSheet(
    here: ConflictOption,
    remote: ConflictOption,
    book: Boolean = false,
    onConfirm: (ConflictSide) -> Unit,
    onDecideLater: () -> Unit,
) {
    // No-op until the green implementation replaces the old conflict UI.
}
