package com.example.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.example.R

@Composable
internal fun PageActionDropdown(
    expanded: Boolean,
    index: Int,
    totalCount: Int,
    canMoveToOtherJournal: Boolean,
    onDismiss: () -> Unit,
    onEditPaper: () -> Unit,
    onDuplicate: () -> Unit,
    onMoveOrder: (Int) -> Unit,
    onRequestCrossJournalMove: () -> Unit,
    onDelete: () -> Unit,
    onSetAsJournalCover: (() -> Unit)? = null
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.common_paper_style_title)) },
            leadingIcon = { Icon(Icons.Outlined.Palette, null) },
            onClick = {
                onDismiss()
                onEditPaper()
            }
        )
        if (onSetAsJournalCover != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.page_menu_set_as_cover)) },
                leadingIcon = { Icon(Icons.Outlined.Image, null) },
                onClick = {
                    onDismiss()
                    onSetAsJournalCover()
                },
                modifier = Modifier.testTag("page_menu_set_as_cover")
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.page_menu_duplicate)) },
            leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
            onClick = {
                onDismiss()
                onDuplicate()
            }
        )
        if (index > 0) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.page_menu_move_prev)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, null) },
                onClick = {
                    onDismiss()
                    onMoveOrder(-1)
                }
            )
        }
        if (index < totalCount - 1) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.page_menu_move_next)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) },
                onClick = {
                    onDismiss()
                    onMoveOrder(1)
                }
            )
        }
        if (canMoveToOtherJournal) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.common_move_to_other_journal)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.DriveFileMove, null) },
                onClick = {
                    onDismiss()
                    onRequestCrossJournalMove()
                }
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.page_menu_delete), color = MaterialTheme.colorScheme.error) },
            leadingIcon = {
                Icon(Icons.Rounded.DeleteOutline, null, tint = MaterialTheme.colorScheme.error)
            },
            onClick = {
                onDismiss()
                onDelete()
            }
        )
    }
}
