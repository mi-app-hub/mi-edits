// Recently Deleted: projects you deleted, kept as Settings › Recently Deleted says. Tap one to put it back; swipe it left to delete it for
// good (your media files stay where they are).
package com.jlees.miedits.deleted

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jlees.miedits.Ask
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.projects.Kind
import com.jlees.miedits.projects.daysLeft
import com.jlees.miedits.projects.trashed
import com.jlees.miedits.ui.common.*

@Composable
fun RecentlyDeletedView(vm: EditsViewModel) {
    val ui = LocalUi.current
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
                Txt("$how Your media files are never deleted.", 13f, ui.cs.onSurfaceVariant, ui.regular, Modifier.listInset().padding(start = 4.dp, bottom = 8.dp), lineHeight = 18f)
            }
            if (list.isEmpty()) item(key = "empty") { EmptyState(if (query.isBlank()) "delete" else "search", if (query.isBlank()) "Nothing Deleted" else "No Matches") }
            items(list, key = { it.id }) { p ->
                SwipeActionRow(
                    onDelete = { vm.deleteForever(p.id) }, Modifier.animateItem(),
                    onEdit = { vm.restore(p.id) }, editIcon = "restore_from_trash", editLabel = "Restore",
                    // it can't be undone, so it asks; the row springs back meanwhile (and goes once you say yes)
                    askDelete = { answer ->
                        answer(false)
                        vm.ask = Ask.Alert("Delete Forever?", "\"${p.name}\" will be deleted for good. Your media files stay where they are. This can't be undone.", "Delete Forever", destructive = true) { vm.deleteForever(p.id) }
                    },
                ) { ListRowPan {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = rowH.dp).listRow().touchable { vm.restore(p.id) }.padding(horizontal = 15.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RowIconTile { Sym(if (p.kind == Kind.VIDEO) "movie" else "graphic_eq", 22f, ui.cs.onSurfaceVariant) }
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
        SheetSearchPill(query, { query = it }, placeholder = "Search", menu = { close ->
            SheetMenuItem("restore_from_trash", "Restore All") { close(); trashed(vm.projects.projects).forEach { vm.projects.restore(it.id) }; Notices.show("Restored all", done = true) }
            SheetMenuItem("delete_forever", "Empty Recently Deleted") { close(); vm.emptyTrash() }
        })
    }
}
