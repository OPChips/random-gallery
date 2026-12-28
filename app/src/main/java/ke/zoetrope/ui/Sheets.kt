package ke.zoetrope.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.exifinterface.media.ExifInterface
import ke.zoetrope.BuildConfig
import ke.zoetrope.data.Library
import ke.zoetrope.data.Photo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** 底部面板外壳:顶部圆角卡片 + 抓手条 + 标题行;吞掉自身触摸 */
@Composable
private fun SheetShell(
    title: String,
    tag: String? = null,
    onClose: () -> Unit,
    maxHeightFraction: Float = 0.8f,
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        val maxH = maxHeight * maxHeightFraction
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(max = maxH)
                .background(PanelBlack, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .border(1.dp, Line2, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .blockTouches()
        ) {
            Box(
                Modifier.padding(top = 10.dp, bottom = 2.dp).size(width = 36.dp, height = 4.dp)
                    .background(Color(0x2AFFFFFF), RoundedCornerShape(999.dp))
                    .align(Alignment.CenterHorizontally)
            )
            Row(
                Modifier.fillMaxWidth().padding(start = 22.dp, end = 10.dp, top = 4.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    title, color = Paper, fontSize = 16.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
                if (tag != null) {
                    Text(tag, color = Safelight, fontSize = 10.sp, fontFamily = PlexMono, letterSpacing = 0.16.em)
                    Spacer(Modifier.width(4.dp))
                }
                Box(
                    Modifier.size(44.dp).clip8(22).clickable { onClose() },
                    contentAlignment = Alignment.Center
                ) { Text("✕", color = DimText, fontSize = 15.sp) }
            }
            Box(Modifier.fillMaxWidth().padding(horizontal = 22.dp).height(1.dp).background(LineDark))
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(top = 4.dp)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = 16.dp),
                content = content
            )
        }
    }
}

/** 设置行:左标题(可带一行说明)+ 右控件 */
@Composable
private fun SheetRow(
    title: String,
    hint: String? = null,
    onClick: (() -> Unit)? = null,
    right: @Composable RowScope.() -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 22.dp, vertical = 10.dp)
            .heightIn(min = 28.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Paper, fontSize = 14.sp)
            if (hint != null) Text(hint, color = DimText, fontSize = 10.5.sp, lineHeight = 14.sp)
        }
        Spacer(Modifier.width(12.dp))
        right()
    }
}

/** 分段选择:选中 = 纸白底黑字(与设计稿 .seg span.on 一致) */
@Composable
private fun Seg(opts: List<Pair<String, String>>, cur: String, onPick: (String) -> Unit) {
    Row(
        Modifier.background(Color(0x0DFFFFFF), RoundedCornerShape(9.dp)).padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        opts.forEach { (v, label) ->
            val on = v == cur
            Box(
                Modifier.clip8(7)
                    .background(if (on) Paper else Color.Transparent)
                    .clickable { if (!on) onPick(v) }
                    .padding(horizontal = 11.dp, vertical = 6.dp)
            ) {
                Text(label, color = if (on) Color(0xFF111111) else DimText, fontSize = 11.sp, fontFamily = PlexMono)
            }
        }
    }
}

/** 开关:on = 实心红底 + 白 knob(与设计稿 .sw.on 一致) */
@Composable
private fun Switch(on: Boolean, onToggle: () -> Unit) {
    Box(
        Modifier.width(44.dp).height(26.dp).clip8(999)
            .background(if (on) Safelight else Color(0x1CFFFFFF))
            .clickable { onToggle() }
            .padding(3.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(Modifier.size(20.dp).background(if (on) Color.White else Color(0xFF9A9A9A), RoundedCornerShape(999.dp)))
    }
}

@Composable
private fun Divider() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 22.dp).height(1.dp).background(Color(0x0DFFFFFF)))
}

@Composable
private fun Section(label: String) {
    Text(
        label, color = DimText, fontSize = 9.5.sp, fontFamily = PlexMono, letterSpacing = 0.18.em,
        modifier = Modifier.padding(start = 22.dp, top = 10.dp, bottom = 0.dp)
    )
}

/** ── 设置面板 ── */
@Composable
fun SettingsSheet(
    lib: Library,
    toast: ToastFn,
    partialAccess: Boolean,
    onManagePhotos: () -> Unit,
    onClose: () -> Unit,
) {
    var startupDlg by remember { mutableStateOf(false) }
    fun saved(name: String) = toast("⚙ $name 已保存", null, null)

    SheetShell(title = "设置", onClose = onClose, maxHeightFraction = 0.88f) {
        Section("放映")
        SheetRow(title = "放映间隔") {
            Seg(
                listOf("3" to "3s", "5" to "5s", "10" to "10s"),
                if (lib.speed <= 4f) "3" else if (lib.speed <= 7f) "5" else "10"
            ) { lib.setSpeed(it.toFloat()); saved("放映间隔") }
        }
        Divider()
        SheetRow(title = "播完一轮") {
            Seg(listOf("reshuffle" to "重洗继续", "stop" to "停止"), lib.loop) { lib.setLoop(it); saved("播完行为") }
        }
        Divider()
        SheetRow(title = "切图过渡") {
            Seg(listOf("fade" to "淡入", "slide" to "位移", "none" to "无"), lib.transition) {
                lib.setTransition(it); saved("切图过渡")
            }
        }
        Divider()
        SheetRow(title = "进度细线", hint = "放映时底部显示倒计时") {
            Switch(on = lib.edgebar) { lib.setEdgebar(!lib.edgebar); saved("进度细线") }
        }

        Section("启动")
        SheetRow(title = "启动首图", onClick = { startupDlg = true }) {
            Text(
                startupLabel(lib), color = Tungsten, fontSize = 11.sp, fontFamily = PlexMono,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 170.dp)
            )
            Text("  ›", color = DimText, fontSize = 15.sp)
        }
        Divider()
        SheetRow(title = "启动自动放映", hint = "打开 App 直接开始随机幻灯片") {
            Switch(on = lib.autoplay) { lib.setAutoplay(!lib.autoplay); saved("启动自动放映") }
        }

        Section("显示")
        SheetRow(title = "信息角标", hint = "左下角显示拍摄时间与文件名") {
            Switch(on = lib.caption) { lib.setCaption(!lib.caption); saved("信息角标") }
        }
        Divider()
        SheetRow(title = "背景") {
            Seg(listOf("system" to "暗房黑", "dark" to "纯黑"), lib.theme) { lib.setTheme(it); saved("背景") }
        }

        Section("其他")
        SheetRow(
            title = "照片权限",
            hint = if (partialAccess) "只授权了部分照片 · 点按添加更多" else null,
            onClick = if (partialAccess) onManagePhotos else null
        ) {
            Text(
                if (partialAccess) "部分照片" else "全部照片",
                color = if (partialAccess) Tungsten else DimText, fontSize = 11.sp, fontFamily = PlexMono
            )
            if (partialAccess) Text("  ›", color = DimText, fontSize = 15.sp)
        }
        Divider()
        SheetRow(title = "关于") {
            Text(
                "走马灯 ZT-01 · v${BuildConfig.VERSION_NAME}",
                color = DimText, fontSize = 10.5.sp, fontFamily = PlexMono
            )
        }
    }

    // 启动首图对话框(单选,与设计稿 .dlg/.dop 一致)
    if (startupDlg) {
        BackHandler { startupDlg = false }
        val folders = remember(lib.photos) { lib.folders() }
        DialogShell(onDismiss = { startupDlg = false }) {
            Text(
                "启动首图", color = Paper, fontSize = 15.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 12.dp, bottom = 10.dp)
            )
            RadioRow("接着上次看", lib.startup == "last") {
                lib.setStartup("last"); saved("启动首图"); startupDlg = false
            }
            RadioRow("随机一张", lib.startup == "random") {
                lib.setStartup("random"); saved("启动首图"); startupDlg = false
            }
            RadioRow("最新一张", lib.startup == "newest") {
                lib.setStartup("newest"); saved("启动首图"); startupDlg = false
            }
            RadioRow("固定文件夹里随机一张", lib.startup == "fixed") {
                // 先选文件夹;没有文件夹时不切换
                if (folders.isNotEmpty()) {
                    if (lib.fixedBucket.isEmpty() || folders.none { it.bucketId == lib.fixedBucket })
                        lib.setFixedBucket(folders.first().bucketId)
                    lib.setStartup("fixed"); saved("启动首图")
                }
            }
            if (lib.startup == "fixed") {
                Column(
                    Modifier.padding(start = 40.dp, end = 4.dp).heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    folders.forEach { f ->
                        val on = lib.fixedBucket == f.bucketId
                        Row(
                            Modifier.fillMaxWidth().clip8().clickable {
                                lib.setFixedBucket(f.bucketId); saved("固定文件夹")
                            }.padding(horizontal = 8.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                f.name, color = if (on) Safelight else Paper, fontSize = 13.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                            )
                            Text("${f.count}", color = DimText, fontSize = 10.sp, fontFamily = PlexMono)
                            if (on) Text("  ✓", color = Safelight, fontSize = 12.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "完成", color = Safelight, fontSize = 13.sp,
                modifier = Modifier.align(Alignment.End).clip8().clickable { startupDlg = false }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }
    }
}

private fun startupLabel(lib: Library): String = when (lib.startup) {
    "random" -> "随机一张"
    "newest" -> "最新一张"
    "fixed" -> {
        val n = lib.photos.firstOrNull { it.bucketId == lib.fixedBucket }?.bucketName
        if (n != null) "固定 · $n" else "固定文件夹"
    }
    else -> "接着上次看"
}

@Composable
private fun RadioRow(label: String, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip8(10).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(18.dp).border(1.5.dp, if (on) Safelight else Color(0xFF3A3A44), RoundedCornerShape(999.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (on) Box(Modifier.size(9.dp).background(Safelight, RoundedCornerShape(999.dp)))
        }
        Spacer(Modifier.width(12.dp))
        Text(label, color = if (on) Paper else DimText, fontSize = 14.sp)
    }
}

/** ── EXIF 面板:标题即文件名 + 红色 EXIF 标签,路径金色 ── */
@Composable
fun ExifSheet(photo: Photo, isFav: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    var exifLines by remember(photo.id) { mutableStateOf<List<Pair<String, String>>?>(null) }
    var shotAt by remember(photo.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(photo.id) {
        val lines = mutableListOf<Pair<String, String>>()
        try {
            withContext(Dispatchers.IO) {
                // 走 ContentResolver 读(分区存储下比直接读文件路径可靠)
                context.contentResolver.openInputStream(photo.uri)?.use {
                    val ex = ExifInterface(it)
                    // 原始拍摄时间优先(媒体库没记拍摄时间时,列表里用的是入库时间)
                    ex.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                        ?.takeIf { s -> s.length >= 16 && !s.startsWith("0000") }
                        ?.let { s -> shotAt = s.substring(0, 16) }
                    val make = ex.getAttribute(ExifInterface.TAG_MAKE)?.trim()
                    val model = ex.getAttribute(ExifInterface.TAG_MODEL)?.trim()
                    val iso = ex.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
                    val f = ex.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)
                    val exp = ex.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)
                    val focal = ex.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0)
                    val cam = listOfNotNull(make, model).filter { s -> s.isNotEmpty() }
                        .let { l -> if (l.size == 2 && l[1].startsWith(l[0], ignoreCase = true)) listOf(l[1]) else l }
                        .joinToString(" ")
                    if (cam.isNotEmpty()) lines.add("机身" to cam)
                    if (f > 0) lines.add("光圈" to "f/" + trimNum(f))
                    if (exp > 0) lines.add("快门" to if (exp < 1) "1/${Math.round(1 / exp)}s" else "${trimNum(exp)}s")
                    if (iso != null) lines.add("ISO" to iso)
                    if (focal > 0) lines.add("焦距" to "${trimNum(focal)}mm")
                }
            }
        } catch (_: Exception) { }
        exifLines = lines
    }

    SheetShell(title = photo.name, tag = "EXIF", onClose = onClose, maxHeightFraction = 0.7f) {
        ExifRow("拍摄时间", shotAt ?: fmtDate(photo.dateTaken))
        ExifRow("分辨率", if (photo.width > 0) "${photo.width} × ${photo.height}" else "—")
        if (photo.size > 0) ExifRow("大小", fmtSize(photo.size))
        exifLines?.forEach { (k, v) -> ExifRow(k, v) }
        if (exifLines?.isEmpty() == true) ExifRow("EXIF", "无拍摄参数")
        ExifRow("文件夹", photo.bucketName)
        ExifRow("收藏", if (isFav) "$HEART 是" else "否")
        ExifRow("路径", photo.path.ifEmpty { photo.uri.toString() }, gold = true)
    }
}

@Composable
private fun ExifRow(k: String, v: String, gold: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 7.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(k, color = DimText, fontSize = 11.5.sp, modifier = Modifier.width(72.dp))
        Text(
            v, color = if (gold) Tungsten else Paper,
            fontSize = 11.5.sp, fontFamily = PlexMono, lineHeight = 17.sp
        )
    }
}

private fun trimNum(d: Double): String =
    if (d == Math.floor(d)) d.toLong().toString() else String.format(Locale.US, "%.1f", d)

private fun fmtSize(b: Long): String = when {
    b >= 1024L * 1024 -> String.format(Locale.US, "%.1f MB", b / 1024.0 / 1024.0)
    b >= 1024 -> String.format(Locale.US, "%.0f KB", b / 1024.0)
    else -> "$b B"
}
