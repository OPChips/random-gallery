package ke.zoetrope.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import ke.zoetrope.data.Library
import ke.zoetrope.data.Photo

/** 印样/网格:某文件夹的照片墙。长按进入多选,可批量移入回收站;点单张回大图。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ContactSheet(
    lib: Library,
    bucketId: String,
    toast: ToastFn,
    onOpenPhoto: (Photo) -> Unit,
    onTrash: (Set<Long>) -> Unit,
    onHideFolder: () -> Unit,
    onClose: () -> Unit,
) {
    val photos = remember(lib.photos, lib.ignored) {
        lib.photos.filter { it.bucketId == bucketId && it.id !in lib.ignored }
    }
    val name = remember(lib.photos) { lib.photos.firstOrNull { it.bucketId == bucketId }?.bucketName ?: "文件夹" }
    var sel by remember { mutableStateOf<Set<Long>>(emptySet()) }
    // 删除/外部变化后,选择里不存在的 id 自动剔除
    LaunchedEffect(photos) { sel = sel.filter { id -> photos.any { it.id == id } }.toSet() }
    val curId = lib.current()?.id
    val haptics = LocalHapticFeedback.current
    val gridState = rememberLazyGridState()
    // 打开时滚到当前看的那张
    LaunchedEffect(Unit) {
        val at = photos.indexOfFirst { it.id == curId }
        if (at > 0) gridState.scrollToItem(at)
    }

    // 多选中按返回 = 先退出多选
    BackHandler(enabled = sel.isNotEmpty()) { sel = emptySet() }

    Column(Modifier.fillMaxSize().background(FilmBlack).blockTouches()) {
        // 头栏(垫状态栏安全区)
        Row(
            Modifier.fillMaxWidth().background(PanelBlack)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 6.dp, vertical = 6.dp)
                .heightIn(min = 52.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (sel.isEmpty()) {
                HeadBtn("←", onClick = onClose)
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text(
                        name, color = Paper, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Serif, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "CONTACT SHEET · ${photos.size} FRAMES · 长按多选",
                        color = DimText, fontSize = 9.sp, fontFamily = PlexMono, letterSpacing = 0.08.em,
                        maxLines = 1
                    )
                }
                Text(
                    "隐藏文件夹", color = DimText, fontSize = 12.sp,
                    modifier = Modifier.clip8().clickable { onHideFolder() }.padding(horizontal = 12.dp, vertical = 10.dp)
                )
            } else {
                HeadBtn("✕") { sel = emptySet() }
                Text(
                    "已选 ${sel.size}", color = Safelight, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 4.dp)
                )
                Spacer(Modifier.weight(1f))
                val all = sel.size == photos.size
                Text(
                    if (all) "全不选" else "全选", color = Paper, fontSize = 13.sp,
                    modifier = Modifier.clip8().clickable {
                        sel = if (all) emptySet() else photos.map { it.id }.toSet()
                    }.padding(horizontal = 12.dp, vertical = 10.dp)
                )
                Spacer(Modifier.width(4.dp))
                Box(
                    Modifier.clip8(999).background(Color(0x2EFF4B2E))
                        .border(1.dp, Safelight, RoundedCornerShape(999.dp))
                        .clickable { onTrash(sel.toSet()) }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) { Text("移入回收站", color = Safelight, fontSize = 12.sp) }
                Spacer(Modifier.width(8.dp))
            }
        }

        if (photos.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("这个文件夹里没有可显示的照片", color = DimText, fontSize = 12.sp)
            }
            return@Column
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 108.dp),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 3.dp, top = 3.dp, end = 3.dp,
                bottom = 3.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            ),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            items(photos, key = { it.id }) { p ->
                val on = p.id in sel
                val cur = curId == p.id
                Box(
                    Modifier.aspectRatio(1f)
                        .clip8(4)
                        .background(PanelBlack)
                        .combinedClickable(
                            onClick = {
                                if (sel.isEmpty()) onOpenPhoto(p)
                                else sel = if (on) sel - p.id else sel + p.id
                            },
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                sel = if (on) sel - p.id else sel + p.id
                            }
                        )
                ) {
                    AsyncImage(p.uri, p.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    if (sel.isNotEmpty()) {
                        // 多选态:选中变暗 + 红勾;未选显示空圈
                        if (on) Box(Modifier.fillMaxSize().background(Color(0x66000000)))
                        Box(
                            Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp)
                                .background(if (on) Safelight else Color(0x55000000), RoundedCornerShape(999.dp))
                                .border(1.5.dp, if (on) Safelight else Color(0xCCFFFFFF), RoundedCornerShape(999.dp)),
                            contentAlignment = Alignment.Center
                        ) { if (on) Text("✓", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    }
                    if (p.id in lib.favs) {
                        Text(
                            HEART, color = Safelight, fontSize = 12.sp,
                            modifier = Modifier.align(Alignment.BottomStart).padding(5.dp)
                        )
                    }
                    if (cur) Box(Modifier.fillMaxSize().border(2.dp, Safelight, RoundedCornerShape(4.dp)))
                }
            }
        }
    }
}

@Composable
private fun HeadBtn(label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip8(22).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Text(label, color = Paper, fontSize = 18.sp) }
}
