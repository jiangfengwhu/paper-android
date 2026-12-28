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
            text = { Text("彩页底色与纸张底纹") },
            leadingIcon = { Icon(Icons.Outlined.Palette, null) },
            onClick = {
                onDismiss()
                onEditPaper()
            }
        )
        if (onSetAsJournalCover != null) {
            DropdownMenuItem(
                text = { Text("设为笔记本封面") },
                leadingIcon = { Icon(Icons.Outlined.Image, null) },
                onClick = {
                    onDismiss()
                    onSetAsJournalCover()
                },
                modifier = Modifier.testTag("page_menu_set_as_cover")
            )
        }
        DropdownMenuItem(
            text = { Text("复制此页") },
            leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
            onClick = {
                onDismiss()
                onDuplicate()
            }
        )
        if (index > 0) {
            DropdownMenuItem(
                text = { Text("向前移动一页") },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, null) },
                onClick = {
                    onDismiss()
                    onMoveOrder(-1)
                }
            )
        }
        if (index < totalCount - 1) {
            DropdownMenuItem(
                text = { Text("向后移动一页") },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) },
                onClick = {
                    onDismiss()
                    onMoveOrder(1)
                }
            )
        }
        if (canMoveToOtherJournal) {
            DropdownMenuItem(
                text = { Text("移动到其他笔记本") },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.DriveFileMove, null) },
                onClick = {
                    onDismiss()
                    onRequestCrossJournalMove()
                }
            )
        }
        DropdownMenuItem(
            text = { Text("删除此页", color = MaterialTheme.colorScheme.error) },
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
