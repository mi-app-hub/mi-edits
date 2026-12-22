// Recently Deleted: projects you deleted, kept as Settings › Recently Deleted says. Tap one to put it back; swipe it left
// or hold it to delete it for good (the phone's own photos and videos stay; mi. Edits' copies and recordings go).
package com.jlees.miedits.deleted

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jlees.miedits.Ask
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.projects.daysLeft
import com.jlees.miedits.projects.trashed
import com.jlees.miedits.ui.common.*

@Composable
fun RecentlyDeletedView(vm: EditsViewModel) {
    val ui = LocalUi.current
    val haptics = LocalHaptics.current
    var query by remember { mutableStateOf("") }
    val now = remember { System.currentTimeMillis() }
    val keep = vm.settings.keepDeleted
    val list = trashed(vm.projects.projects).filter { query.isBlank() || it.name.contains(query, true) }
    val rowH = rowHeight(vm.settings.uiPadding, vm.settings.fontScale) + 8f
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(), contentPadding = PaddingValues(start = listSides(), end = listSides(), top = 8.dp, bottom = sheetPillSpace()),
            verticalArrangement = Arrangement.spacedBy(listGap().dp),
        ) {
            item(key = "info") {
                val how = "Projects stay here for ${keep.label.lowercase()}, then they're gone for good."
                Txt("$how Photos and videos on your phone are never deleted.", 13f, ui.cs.onSurfaceVariant, ui.regular, Modifier.listInset().padding(start = 4.dp, bottom = 8.dp), lineHeight = 18f)
            }
            if (list.isEmpty()) item(key = "empty") { EmptyState(if (query.isBlank()) "delete" else "search", if (query.isBlank()) "Nothing Deleted" else "No Matches") }
            items(list, key = { it.id }) { p ->
                // it can't be undone, so it asks (the swipe's row springs back meanwhile, and goes once you say yes)
                val askForever = {
                    vm.ask = Ask.Alert("Delete Forever?", "\"${p.name}\" will be deleted for good. ${com.jlees.miedits.projects.GONE_FOR_GOOD_MEDIA} This can't be undone.", "Delete Forever", destructive = true) { vm.deleteForever(p.id) }
                }
                SwipeActionRow(
                    onDelete = { vm.deleteForever(p.id) }, Modifier.animateItem(),
                    onEdit = { vm.restore(p.id) }, editIcon = "restore_from_trash", editLabel = "Restore", deleteLabel = "Delete Forever",
                    askDelete = { answer -> answer(false); askForever() },
                ) { ListRowPan {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = rowH.dp).listRow()
                            // tap to restore, hold to delete for good (as the swipe does)
                            .combinedClickable(onClick = { vm.restore(p.id) }, onLongClickLabel = "Delete Forever", onLongClick = { haptics?.longPress(); askForever() })
                            .then(LocalRowActions.current).padding(horizontal = 15.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RowIconTile { Sym(p.kind.icon, 22f, ui.cs.onSurfaceVariant) }
                        Column(Modifier.weight(1f)) {
                            Txt(p.name, 16f, ui.cs.onSurface, ui.bold, maxLines = 1)
                            val d = daysLeft(p, now, keep.days)
                            Txt(if (d == 1) "1 day left" else "$d days left", 12f, ui.cs.primary, ui.semibold, maxLines = 1)
                        }
                        Sym("restore_from_trash", 22f, ui.cs.onSurfaceVariant, label = "Restore")
                    }
                } }
            }
        }
        // (nothing to restore or empty: no menu)
        SheetSearchPill(query, { query = it }, placeholder = "Search", menu = if (trashed(vm.projects.projects).isEmpty()) null else { close ->
            SheetMenuItem("restore_from_trash", "Restore All") { close(); vm.restoreAll() }
            SheetMenuItem("delete_forever", "Empty Recently Deleted") { close(); vm.emptyTrash() }
        })
    }
}
