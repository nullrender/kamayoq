package app.kamayoq.android

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.kamayoq.core.progress.ConflictComparison
import app.kamayoq.core.progress.ConflictPoint
import app.kamayoq.core.progress.ConflictSide
import app.kamayoq.core.progress.ReadingPosition
import app.kamayoq.core.progress.StripPosition
import app.kamayoq.core.progress.TextPosition
import app.kamayoq.data.ConflictChoiceUndo
import app.kamayoq.data.StoredAlternative
import app.kamayoq.data.StoredChapter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Formats a reading timestamp for the conflict sheet in the device's local time zone and locale. */
internal fun conflictDateText(at: Instant, zone: ZoneId = ZoneId.systemDefault()): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withZone(zone)
        .format(at)

/** Formats a page or section position for the conflict sheet and its Undo notice. */
internal fun conflictPositionText(resources: Resources, page: Int, total: Int, sections: Boolean = false): String = when {
    sections && page >= total -> resources.getString(R.string.position_book_end)
    sections -> resources.getString(R.string.position_section, page + 1, total)
    page >= total -> resources.getString(R.string.position_end)
    else -> resources.getString(R.string.position_page, page + 1, total)
}

@Composable
internal fun conflictPositionText(page: Int, total: Int, sections: Boolean = false): String = when {
    sections && page >= total -> stringResource(R.string.position_book_end)
    sections -> stringResource(R.string.position_section, page + 1, total)
    page >= total -> stringResource(R.string.position_end)
    else -> stringResource(R.string.position_page, page + 1, total)
}

/**
 * Choice made on a cross-chapter conflict sheet carried into the reader for Undo.
 * When [returnToChapterId] is set (conflict opened from inside the reader), Undo returns to that
 * chapter instead of closing the reader.
 */
internal data class PendingConflictUndo(
    val chapterId: String,
    val message: String,
    val undo: ConflictChoiceUndo,
    val returnToChapterId: String? = null,
)

/**
 * Builds and displays the conflict sheet for a cross-chapter conflict (contract, case 5).
 * Calls [onConfirm] with the chosen side and the formatted place text for its Undo notice.
 */
@Composable
internal fun CrossChapterConflictSheet(
    hereChapter: StoredChapter,
    herePosition: ReadingPosition?,
    hereOrder: Int,
    remote: StoredAlternative,
    remoteOrder: Int,
    onConfirm: (ConflictSide, String) -> Unit,
    onDecideLater: () -> Unit,
) {
    val herePlaceText = when (herePosition) {
        is StripPosition -> stringResource(
            R.string.conflict_chapter_position,
            hereChapter.name,
            conflictPositionText(herePosition.page, herePosition.totalPages, sections = false),
        )
        is TextPosition -> stringResource(
            R.string.conflict_chapter_position,
            hereChapter.name,
            conflictPositionText(herePosition.section, herePosition.sections, sections = true),
        )
        null -> hereChapter.name
    }
    val remotePlaceText = stringResource(
        R.string.conflict_chapter_position,
        remote.chapterName,
        conflictPositionText(remote.page, remote.total, sections = false),
    )
    val herePointPlace = when (herePosition) {
        is StripPosition -> herePosition.page
        is TextPosition -> herePosition.section
        null -> null
    }
    val badges = ConflictComparison.compare(
        here = ConflictPoint(at = herePosition?.at, chapterOrder = hereOrder, place = herePointPlace),
        remote = ConflictPoint(at = remote.at, chapterOrder = remoteOrder, place = remote.page),
    )
    val unknownDate = stringResource(R.string.conflict_date_unknown)
    ConflictSheet(
        here = ConflictOption(
            side = ConflictSide.HERE,
            position = herePlaceText,
            date = herePosition?.at?.let { conflictDateText(it) } ?: unknownDate,
            device = stringResource(R.string.conflict_device_this),
            moreRecent = badges.moreRecent == ConflictSide.HERE,
            furtherAhead = badges.furtherAhead == ConflictSide.HERE,
        ),
        remote = ConflictOption(
            side = ConflictSide.REMOTE,
            position = remotePlaceText,
            date = conflictDateText(remote.at),
            device = stringResource(R.string.conflict_device_other),
            moreRecent = badges.moreRecent == ConflictSide.REMOTE,
            furtherAhead = badges.furtherAhead == ConflictSide.REMOTE,
        ),
        book = false,
        onConfirm = { side ->
            onConfirm(side, if (side == ConflictSide.HERE) herePlaceText else remotePlaceText)
        },
        onDecideLater = onDecideLater,
    )
}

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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConflictSheet(
    here: ConflictOption,
    remote: ConflictOption,
    book: Boolean = false,
    onConfirm: (ConflictSide) -> Unit,
    onDecideLater: () -> Unit,
) {
    // Nothing preselected: the person explicitly picks a side before confirming.
    var selected by rememberSaveable { mutableStateOf<ConflictSide?>(null) }
    ModalBottomSheet(
        onDismissRequest = onDecideLater,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = { SheetHandle() },
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.conflict_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                stringResource(if (book) R.string.conflict_hint_book else R.string.conflict_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ConflictOptionCard(
                    option = here,
                    selected = selected == here.side,
                    onSelect = { selected = here.side },
                )
                ConflictOptionCard(
                    option = remote,
                    selected = selected == remote.side,
                    onSelect = { selected = remote.side },
                )
            }
            val current = selected
            Button(
                onClick = { current?.let(onConfirm) },
                enabled = current != null,
                modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
            ) {
                Text(
                    stringResource(
                        if (current == null) R.string.conflict_choose_position else R.string.conflict_continue_here,
                    ),
                )
            }
            TextButton(
                onClick = onDecideLater,
                modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.conflict_decide_later))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConflictOptionCard(
    option: ConflictOption,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    val sideTitle = stringResource(
        if (option.side == ConflictSide.HERE) R.string.conflict_side_here else R.string.conflict_side_kavita,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .sizeIn(minHeight = 48.dp)
            .clip(shape)
            .background(colors.surfaceContainerHigh)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) colors.primary else colors.outlineVariant,
                shape = shape,
            )
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // The whole card is the radio control so TalkBack reads side, position, date, device and badges together.
        RadioButton(selected = selected, onClick = null)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(sideTitle, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
            Text(option.position, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
            Text(
                "${option.date} · ${option.device}",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            if (option.moreRecent || option.furtherAhead) {
                FlowRow(
                    modifier = Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (option.moreRecent) ConflictBadge(stringResource(R.string.conflict_badge_recent))
                    if (option.furtherAhead) ConflictBadge(stringResource(R.string.conflict_badge_ahead))
                }
            }
        }
    }
}

@Composable
private fun ConflictBadge(label: String) {
    val colors = MaterialTheme.colorScheme
    // Neutral surface rather than the action colour: badges inform without suggesting a preselected choice.
    Surface(shape = RoundedCornerShape(50), color = colors.surfaceContainerHighest) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurface,
        )
    }
}
