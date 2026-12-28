@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package ke.zoetrope.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import ke.zoetrope.data.Folder
import ke.zoetrope.data.Library
import ke.zoetrope.data.SKeys

/** 左侧抽屉:收藏 / 全库 / 文件夹(长按隐藏、隐藏行一键恢复、印样入口)/ 已忽略 / 设置 */
@Composable
fun DrawerPanel(
    lib: Library,
    toast: ToastFn,
    onClose: () -> Unit,
    onOpenGrid: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val folders = remember(lib.photos) { lib.folders() }
    val haptics = LocalHapticFeedback.current
    // 首次打开抽屉提示一次「长按文件夹可隐藏」
    LaunchedEffect(Unit) {
        if (folders.isNotEmpty() && lib.firstTime(SKeys.HINT_HIDE)) toast("长按文件夹 · 可从随机池隐藏", null, null)
    }

    fun hide(f: Folder) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        val wasScope = lib.scope == "bucket:${f.bucketId}"
        lib.setHidden(f.bucketId, true)
        if (wasScope) lib.setScope("all")   // 隐藏的正是当前范围 → 回全库,别留一个空画面
        toast("已隐藏「${f.name}」· 不进随机池", "撤销") {
            lib.setHidden(f.bucketId, false)
            if (wasScope) lib.setScope("bucket:${f.bucketId}")
        }
    }

    Column(
        Modifier.fillMaxHeight().widthIn(max = 420.dp).fillMaxWidth(0.82f)
            .background(PanelBlack)
            .blockTouches()
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Start))
            .padding(top = 14.dp)
            .windowInsetsPadding(WindowInsets.navigationBars)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "⟨ 文件夹 ⟩",
                color = Safelight, fontSize = 10.sp, fontFamily = PlexMono, letterSpacing = 0.18.em,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.weight(1f))
            Text("长按隐藏", color = DimText.copy(alpha = 0.7f), fontSize = 10.sp)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(LineDark))

        Column(
            Modifier.weight(1f).fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 6.dp)
        ) {
            // 收藏行
            DrawerRow(
                onClick = { lib.setScope("fav"); onClose() },
                active = lib.scope == "fav"
            ) {
                Box(
                    Modifier.size(44.dp).background(Color(0xFF1A0E0B), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) { Text(HEART, color = Safelight, fontSize = 17.sp) }
                RowText("收藏", "FAVORITES", Modifier.weight(1f))
                CountBadge(lib.favCount())
            }
            // 全库行
            DrawerRow(
                onClick = { lib.setScope("all"); onClose() },
                active = lib.scope == "all"
            ) {
                Box(
                    Modifier.size(44.dp).background(Color(0xFF15151A), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) { Text("ALL", color = DimText, fontSize = 10.sp, fontFamily = PlexMono) }
                RowText("全库", "EVERYTHING", Modifier.weight(1f))
                CountBadge(lib.visibleCount())
            }

            Box(
                Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 8.dp)
                    .height(1.dp).background(LineDark)
            )

            // 文件夹行:最近浏览优先,其余按张数;默认只展示 5 个,可展开/收起
            val sortedFolders = remember(folders, lib.recentBuckets) {
                folders.sortedBy { f -> lib.recentBuckets.indexOf(f.bucketId).takeIf { it >= 0 } ?: Int.MAX_VALUE }
            }
            var showAllFolders by remember { mutableStateOf(false) }
            if (folders.isEmpty()) {
                Text(
                    "还没有扫描到文件夹", color = DimText, fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp)
                )
            }
            (if (showAllFolders) sortedFolders else sortedFolders.take(5)).forEach { f ->
                val hid = f.bucketId in lib.hidden
                DrawerRow(
                    onClick = {
                        if (hid) toast("该文件夹已隐藏 · 点右侧 ⊘ 恢复", null, null)
                        else { lib.setScope("bucket:${f.bucketId}"); onClose() }
                    },
                    onLongClick = if (hid) null else ({ hide(f) }),
                    active = lib.scope == "bucket:${f.bucketId}",
                ) {
                    Box(
                        Modifier.size(44.dp).background(ChipBg, RoundedCornerShape(8.dp)).clip8()
                            .alpha(if (hid) 0.45f else 1f)
                    ) {
                        f.cover?.let {
                            AsyncImage(
                                it.uri, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                                colorFilter = if (hid) ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) else null
                            )
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            f.name, color = if (hid) DimText else Paper, fontSize = 14.sp,
                            textDecoration = if (hid) TextDecoration.LineThrough else null,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        if (f.dir.isNotEmpty())
                            Text(
                                if (hid) "已隐藏 · 不进随机池" else f.dir.uppercase(),
                                color = DimText, fontSize = 9.sp, fontFamily = PlexMono,
                                letterSpacing = 0.06.em, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                    }
                    CountBadge(f.count, dim = hid)
                    if (hid) {
                        Box(
                            Modifier.size(40.dp).clip8().clickable {
                                lib.setHidden(f.bucketId, false)
                                toast("已恢复文件夹「${f.name}」", null, null)
                            },
                            contentAlignment = Alignment.Center
                        ) { Text("⊘", color = Safelight, fontSize = 18.sp) }
                    } else {
                        Box(
                            Modifier.size(40.dp).clip8().clickable { onOpenGrid(f.bucketId) },
                            contentAlignment = Alignment.Center
                        ) { Text("⊞", color = DimText, fontSize = 18.sp) }
                    }
                }
            }
            if (sortedFolders.size > 5) {
                Text(
                    if (showAllFolders) "收起" else "查看全部 ${sortedFolders.size} 个文件夹",
                    color = Safelight, fontSize = 12.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAllFolders = !showAllFolders }
                        .padding(horizontal = 22.dp, vertical = 12.dp)
                )
            }

            // 已忽略(单张不再显示)
            val ignoredPhotos = lib.photos.filter { it.id in lib.ignored }
            if (ignoredPhotos.isNotEmpty()) {
                var expanded by remember { mutableStateOf(false) }
                DrawerRow(onClick = { expanded = !expanded }, active = false) {
                    Box(
                        Modifier.size(44.dp).background(ChipBg, RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center
                    ) { Text("◌", color = Color(0xFF6A6A74), fontSize = 15.sp) }
                    RowText("已忽略", if (expanded) "点缩略图恢复显示" else "长按大图忽略的照片", Modifier.weight(1f))
                    CountBadge(ignoredPhotos.size)
                    Text(if (expanded) "▴" else "▾", color = DimText, fontSize = 12.sp)
                }
                if (expanded) {
                    FlowRow(
                        Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ignoredPhotos.forEach { p ->
                            Box(
                                Modifier.size(52.dp).clip8()
                                    .background(ChipBg)
                                    .clickable {
                                        lib.setIgnored(p.id, false)
                                        toast("已恢复显示", null, null)
                                    }
                            ) {
                                AsyncImage(p.uri, "恢复显示", Modifier.fillMaxSize().alpha(0.55f), contentScale = ContentScale.Crop)
                            }
                        }
                    }
                }
            }
        }

        // 设置行(固定贴底)
        Box(Modifier.fillMaxWidth().height(1.dp).background(LineDark))
        Row(
            Modifier.fillMaxWidth()
                .clickable { onOpenSettings() }
                .padding(horizontal = 22.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("⚙", color = DimText, fontSize = 15.sp)
            Spacer(Modifier.width(10.dp))
            Text("设置", color = Paper, fontSize = 14.sp)
        }
    }
}

@Composable
private fun DrawerRow(
    onClick: () -> Unit,
    active: Boolean,
    onLongClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    Box(
        Modifier.fillMaxWidth()
            .background(if (active) Color(0x14FFFFFF) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        if (active) Box(Modifier.align(Alignment.CenterStart).width(3.dp).height(30.dp).background(Safelight))
        Row(
            Modifier.fillMaxWidth().padding(start = 22.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

@Composable
private fun RowText(name: String, sub: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(name, color = Paper, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (sub.isNotEmpty())
            Text(sub, color = DimText, fontSize = 9.sp, fontFamily = PlexMono, letterSpacing = 0.06.em, maxLines = 1)
    }
}

@Composable
private fun CountBadge(n: Int, dim: Boolean = false) {
    Text(
        "$n",
        color = if (dim) DimText else Paper.copy(alpha = 0.7f),
        fontSize = 11.sp, fontFamily = PlexMono
    )
}
