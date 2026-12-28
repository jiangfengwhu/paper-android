package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.data.local.JournalEntity
import com.example.data.local.PageSearchResult
import com.example.ui.theme.InkCharcoal
import com.example.ui.theme.InkMuted
import com.example.ui.theme.StudioCardSurface
import com.example.ui.theme.StudioTrayBorder
import com.example.ui.theme.TerracottaPrimary

internal fun buildHighlightedQueryText(
    source: String,
    query: String,
    highlightColor: Color = TerracottaPrimary
): AnnotatedString {
    val trimmed = query.trim()
    if (trimmed.isEmpty() || source.isEmpty()) return AnnotatedString(source)
    return buildAnnotatedString {
        var cursor = 0
        while (cursor < source.length) {
            val matchIndex = source.indexOf(trimmed, startIndex = cursor, ignoreCase = true)
            if (matchIndex < 0) {
                append(source.substring(cursor))
                break
            }
            if (matchIndex > cursor) {
                append(source.substring(cursor, matchIndex))
            }
            withStyle(
                SpanStyle(
                    color = highlightColor,
                    fontWeight = FontWeight.SemiBold,
                    background = highlightColor.copy(alpha = 0.14f)
                )
            ) {
                append(source.substring(matchIndex, matchIndex + trimmed.length))
            }
            cursor = matchIndex + trimmed.length
        }
    }
}

private const val GLOBAL_SEARCH_PAGE_BATCH_SIZE = 12

@Composable
internal fun GlobalSearchDialog(
    journals: List<JournalEntity>,
    searchResults: List<PageSearchResult>,
    onSearchQueryChanged: (String) -> Unit,
    onDismiss: () -> Unit,
    onSelectJournal: (String) -> Unit,
    onSelectPage: (journalId: String, pageId: String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val trimmed = query.trim()
    val journalById = remember(journals) { journals.associateBy { it.id } }
    var visiblePageCount by remember(trimmed) { mutableStateOf(GLOBAL_SEARCH_PAGE_BATCH_SIZE) }
    val maxListHeight = (LocalConfiguration.current.screenHeightDp * 0.48f).dp.coerceAtLeast(180.dp)

    LaunchedEffect(trimmed) {
        onSearchQueryChanged(trimmed)
    }

    DisposableEffect(Unit) {
        onDispose {
            onSearchQueryChanged("")
        }
    }

    val matchingJournals = remember(journals, trimmed) {
        if (trimmed.isEmpty()) journals
        else journals.filter { it.title.contains(trimmed, ignoreCase = true) }
    }
    val matchingPages = remember(searchResults, trimmed) {
        if (trimmed.isEmpty()) emptyList() else searchResults
    }
    val displayedPages = remember(matchingPages, visiblePageCount) {
        matchingPages.take(visiblePageCount)
    }
    val remainingPages = (matchingPages.size - displayedPages.size).coerceAtLeast(0)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioCardSurface,
        title = { Text("搜索笔记本与画页", style = MaterialTheme.typography.headlineMedium, color = InkCharcoal) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("输入笔记本名、画页标题或便签关键词…") },
                    singleLine = true,
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(
                                onClick = { query = "" },
                                modifier = Modifier.testTag("global_search_clear_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "清空搜索关键词",
                                    tint = InkMuted
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("global_search_input")
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxListHeight)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (matchingJournals.isNotEmpty()) {
                        Text(
                            text = if (trimmed.isEmpty()) {
                                "全部笔记本（${matchingJournals.size}）"
                            } else {
                                "笔记本（共 ${matchingJournals.size} 本）"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = InkMuted
                        )
                        matchingJournals.forEach { j ->
                            Surface(
                                onClick = { onSelectJournal(j.id) },
                                shape = RoundedCornerShape(12.dp),
                                color = Color.White,
                                border = BorderStroke(1.dp, StudioTrayBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Outlined.LibraryBooks, null, tint = InkCharcoal, modifier = Modifier.size(18.dp))
                                    Text(
                                        text = if (trimmed.isEmpty()) AnnotatedString(j.title) else buildHighlightedQueryText(j.title, trimmed),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = InkCharcoal
                                    )
                                }
                            }
                        }
                    }

                    if (matchingPages.isNotEmpty()) {
                        Text(
                            text = "匹配画页（共 ${matchingPages.size} 条）",
                            style = MaterialTheme.typography.labelLarge,
                            color = InkMuted,
                            modifier = Modifier.testTag("global_search_pages_header")
                        )
                        displayedPages.forEach { p ->
                            val parentTitle = journalById[p.journalId]?.title ?: "手帐"
                            Surface(
                                onClick = { onSelectPage(p.journalId, p.id) },
                                shape = RoundedCornerShape(12.dp),
                                color = Color.White,
                                border = BorderStroke(1.dp, StudioTrayBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("global_search_page_item_${p.id}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = buildHighlightedQueryText(p.title, trimmed),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = InkCharcoal
                                    )
                                    Text(
                                        text = "$parentTitle · 第 ${p.pageIndex + 1} 页",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = InkMuted
                                    )
                                    if (!p.matchedNoteSnippet.isNullOrBlank()) {
                                        Text(
                                            text = buildHighlightedQueryText(p.matchedNoteSnippet, trimmed),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = InkCharcoal.copy(alpha = 0.86f),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.testTag("global_search_snippet_${p.id}")
                                        )
                                    }
                                }
                            }
                        }
                        if (remainingPages > 0) {
                            OutlinedButton(
                                onClick = { visiblePageCount += GLOBAL_SEARCH_PAGE_BATCH_SIZE },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("global_search_show_more_button")
                            ) {
                                Text("展开更多（剩余 $remainingPages 条）")
                            }
                        }
                    }

                    if (matchingJournals.isEmpty() && matchingPages.isEmpty()) {
                        Text(
                            text = if (trimmed.isEmpty()) "暂无可搜索的笔记本" else "未找到与「$trimmed」匹配的内容",
                            color = InkMuted
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}
