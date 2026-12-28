@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ke.zoetrope.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import ke.zoetrope.data.Library
import ke.zoetrope.data.Photo
import ke.zoetrope.data.SKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private const val ZOOM_DECODE_PX = 4096

/** toast 回调:msg + 可选动作(撤销等) */
typealias ToastFn = (String, String?, (() -> Unit)?) -> Unit

@Composable
fun ViewerScreen(
    lib: Library,
    toast: ToastFn,
    zen: Boolean,
    onZen: (Boolean) -> Unit,
    onDrawer: () -> Unit,
    onExif: () -> Unit,
    onTrash: () -> Unit,
    onPickPhotos: (() -> Unit)? = null,   // 非空 = 只授权了部分照片,可去补选
) {
    val pool by remember { derivedStateOf { lib.pool() } }
    val current by remember { derivedStateOf { lib.current() } }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    // 角标/细线用「忽略可见性」的导航栏高度:沉浸隐藏系统栏时不跳位
    val navPad = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding()

    // ── 布局/手势状态 ──
    var box by remember { mutableStateOf(IntSize(1, 1)) }
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var dragX by remember { mutableStateOf(0f) }
    var lastSwipeAt by remember { mutableStateOf(0L) }

    // ── 过渡:双层图交叉(新图解码完成后才开始淡入,避免闪黑)──
    var front by remember { mutableStateOf<Photo?>(null) }
    var back by remember { mutableStateOf<Photo?>(null) }
    var frontReady by remember { mutableStateOf(false) }
    val trans = remember { Animatable(1f) }

    // ── 放映计时 ──
    val prog = remember { Animatable(0f) }

    /** 照片在屏幕上 Fit 后的尺寸(px),用于限制平移边界 */
    fun fitted(p: Photo?): Pair<Float, Float> {
        val w = box.width.toFloat(); val h = box.height.toFloat()
        if (p == null || p.width <= 0 || p.height <= 0) return w to h
        val s = min(w / p.width, h / p.height)
        return p.width * s to p.height * s
    }
    fun clampOffset(o: Offset, s: Float, p: Photo? = current): Offset {
        val (cw, ch) = fitted(p)
        val mx = max(0f, (cw * s - box.width) / 2f)
        val my = max(0f, (ch * s - box.height) / 2f)
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }

    val currentId = current?.id
    // 当前张变化 → 复位缩放并播放过渡动画
    LaunchedEffect(currentId) {
        scale = 1f; offset = Offset.Zero; dragX = 0f
        val p = current ?: run { front = null; back = null; return@LaunchedEffect }
        if (front?.id == p.id) return@LaunchedEffect
        if (lib.transition == "none" || front == null) {
            back = null; frontReady = false; front = p; trans.snapTo(1f)
            return@LaunchedEffect
        }
        back = front
        frontReady = false
        front = p
        trans.snapTo(0f)
        // 等新图解码(最多 1.2s),再做 280ms 过渡;解码失败也照常过渡
        withTimeoutOrNull(1200) { snapshotFlow { frontReady }.first { it } }
        trans.animateTo(1f, tween(280, easing = FastOutSlowInEasing))
        back = null
    }
    // 记住最后看的
    LaunchedEffect(currentId) { lib.saveLast(current) }
    // 放映中预载队列下一张,切图时直接从内存缓存出图
    LaunchedEffect(lib.playing, lib.qp, lib.queue) {
        if (!lib.playing) return@LaunchedEffect
        val next = lib.queue.getOrNull(lib.qp + 1) ?: return@LaunchedEffect
        context.imageLoader.enqueue(
            ImageRequest.Builder(context).data(next.uri).size(box.width, box.height).build()
        )
    }

    // 放映计时 + 进度(细线):暂停时冻结,恢复从断点续播;换了照片则断点作废
    var resumeFrom by remember { mutableStateOf(0f) }
    var resumeKey by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(lib.playing, lib.paused, lib.speed, lib.queue, lib.qp, lib.round) {
        if (!lib.playing) { prog.snapTo(0f); resumeFrom = 0f; return@LaunchedEffect }
        val key = lib.queue.getOrNull(lib.qp)?.id
        if (key != resumeKey) { resumeFrom = 0f; resumeKey = key }
        prog.snapTo(resumeFrom)
        if (lib.paused || lib.queue.isEmpty()) return@LaunchedEffect
        try {
            // 图解码出来才开始计时,否则 1s 档可能还没看到就切走了(解码卡住最多等 3s)
            withTimeoutOrNull(3000) { snapshotFlow { front?.id == key && frontReady }.first { it } }
            val from = resumeFrom
            prog.animateTo(1f, tween(((1f - from) * lib.speed * 1000).toInt().coerceAtLeast(1), easing = LinearEasing))
            resumeFrom = 0f
            lib.advance(1)
        } catch (e: CancellationException) {
            if (lib.paused) resumeFrom = prog.value   // 被暂停打断:记住断点
            throw e
        }
    }

    // 禅模式:放映中 3s 无操作自动沉浸;暂停时弹出控制并保持;看图态轻点开关
    LaunchedEffect(lib.playing, lib.paused, zen) {
        when {
            lib.playing && lib.pendingAuto -> { lib.pendingAuto = false; onZen(true) }
            lib.playing && lib.paused -> onZen(false)
            lib.playing && !zen -> { delay(3000); onZen(true) }
        }
    }
    // 一轮播完自动停止:弹出控制栏并提示,别让用户对着静止画面以为卡住了
    val finishedBefore = remember { lib.finished }
    LaunchedEffect(lib.finished) {
        if (lib.finished > finishedBefore) {
            onZen(false)
            toast("■ 放映结束 · 本轮 ${lib.finishedCount} 张已播完", null, null)
        }
    }
    // 启动引导:先亮出控制栏 2.5s 再淡出进入沉浸,让人知道控制在哪、怎么呼出;
    // 期间只要碰过屏幕/按钮就不再自动收起,以用户操作为准
    var introArmed by remember { mutableStateOf(true) }
    LaunchedEffect(lib.loaded) {
        if (!lib.loaded || pool.isEmpty()) return@LaunchedEffect
        if (lib.firstTime(SKeys.HINT_TAP)) {
            delay(600)
            toast("轻点中间 · 呼出控制   两侧 · 翻页", null, null)
            delay(1900)
        } else delay(2500)
        if (introArmed && !lib.playing) onZen(true)
        introArmed = false
    }

    // 缩放查看时暂停,缩回 1x 自动恢复
    LaunchedEffect(scale > 1f) {
        if (scale > 1f) lib.pauseForInteraction() else lib.autoResume()
    }

    fun page(dir: Int) {
        scale = 1f; offset = Offset.Zero; dragX = 0f
        if (lib.playing) lib.advance(dir) else lib.pageManual(dir)
    }

    fun animateZoom(toScale: Float, toOffset: Offset) {
        val s0 = scale; val o0 = offset
        scope.launch {
            animate(0f, 1f, animationSpec = tween(220, easing = FastOutSlowInEasing)) { t, _ ->
                scale = s0 + (toScale - s0) * t
                offset = Offset(o0.x + (toOffset.x - o0.x) * t, o0.y + (toOffset.y - o0.y) * t)
            }
        }
    }

    // 手势协程只建一次,读 zen/onZen 要走最新值
    val zenNow by rememberUpdatedState(zen)
    val onZenNow by rememberUpdatedState(onZen)
    val toastNow by rememberUpdatedState(toast)

    fun onCenterTap() {
        introArmed = false
        if (lib.playing) {
            lib.togglePause()
            onZenNow(!lib.paused)       // 暂停 = 弹出控制并保持;恢复 = 立即收起
        } else onZenNow(!zenNow)        // 看图态:轻点开/关控制
    }

    fun onDoubleTap(pos: Offset) {
        if (scale > 1f) animateZoom(1f, Offset.Zero)
        else {
            val c = Offset(box.width / 2f, box.height / 2f)
            val target = 2.5f
            // 以点按处为中心放大:该点放大后仍停在手指下
            val o = Offset((c.x - pos.x) * (target - 1f), (c.y - pos.y) * (target - 1f))
            animateZoom(target, clampOffset(o, target))
        }
    }

    fun onLongPress() {
        val p = current ?: return
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        lib.setIgnored(p.id, true)
        toastNow("◌ 已不再显示这张 · 文件不动", "撤销") {
            lib.setIgnored(p.id, false)
            if (!lib.playing) lib.jumpTo(p)   // 撤销 = 回到刚才那张
            toastNow("已恢复显示", null, null)
        }
    }

    Box(
        Modifier.fillMaxSize().background(ztBg(lib.theme))
            .onSizeChanged { box = it }
            .pointerInput(Unit) {
                val slop = viewConfiguration.touchSlop
                val longMs = viewConfiguration.longPressTimeoutMillis
                val dblMs = viewConfiguration.doubleTapTimeoutMillis
                awaitEachGesture {
                    // 控制栏/按钮已消费的按下不算看图手势
                    val down = awaitFirstDown(requireUnconsumed = true)
                    val downAt = down.uptimeMillis
                    var moved = false        // 超过 touchSlop = 拖动,取消点按/长按
                    var multi = false        // 出现第二指 = 捏合
                    var longFired = false
                    var stolen = false       // 子控件(按钮)消费了抬起 = 不是看图点按
                    var travel = Offset.Zero
                    dragX = 0f
                    var lastEvent: PointerEvent? = null
                    while (true) {
                        val waitLong = !moved && !multi && !longFired
                        val event = if (waitLong) {
                            val elapsed = (lastEvent?.changes?.firstOrNull()?.uptimeMillis ?: downAt) - downAt
                            withTimeoutOrNull(max(1L, longMs - elapsed)) { awaitPointerEvent() }
                        } else awaitPointerEvent()
                        if (event == null) {
                            // 按住不动到时:长按 = 不再显示(仅 1x 时,放大看图时长按无动作)
                            longFired = true
                            if (scale == 1f) onLongPress()
                            continue
                        }
                        lastEvent = event
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) {
                            if (!multi && event.changes.any { it.isConsumed }) stolen = true
                            break
                        }
                        if (pressed.size >= 2) {
                            multi = true
                            val z = event.calculateZoom()
                            val pan = event.calculatePan()
                            val cen = event.calculateCentroid()
                            val ns = (scale * z).coerceIn(1f, 5f)
                            if (ns == 1f) {
                                offset = Offset.Zero
                            } else if (cen != Offset.Unspecified) {
                                // 以双指中心为锚点缩放
                                val c = Offset(box.width / 2f, box.height / 2f)
                                val rel = cen - c
                                val o = rel - (rel - offset) * (ns / scale) + pan
                                offset = clampOffset(o, ns)
                            }
                            scale = ns
                            dragX = 0f
                            event.changes.forEach { it.consume() }
                        } else {
                            val change = pressed.first()
                            val d = change.positionChange()
                            travel += d
                            if (!moved && travel.getDistance() > slop) moved = true
                            if (scale > 1f) {
                                if (moved) offset = clampOffset(offset + d, scale)
                                change.consume()
                            } else if (moved && !multi && !longFired) {
                                dragX += d.x
                            }
                        }
                    }
                    val upPos = lastEvent?.changes?.firstOrNull()?.position ?: down.position
                    when {
                        multi || longFired || stolen -> {}
                        moved -> {
                            if (scale == 1f && abs(dragX) > 42 * density.density && abs(dragX) > abs(travel.y)) {
                                lastSwipeAt = System.currentTimeMillis()
                                page(if (dragX < 0) 1 else -1)
                            }
                        }
                        else -> {
                            // 点按:1x 时两侧 20% 直接翻页(不等双击);其余区域等双击超时再算单击
                            val edgeL = upPos.x < box.width * 0.2f
                            val edgeR = upPos.x > box.width * 0.8f
                            if (scale == 1f && (edgeL || edgeR)) {
                                page(if (edgeL) -1 else 1)
                            } else {
                                val second = withTimeoutOrNull(dblMs) {
                                    awaitFirstDown(requireUnconsumed = false)
                                }
                                if (second != null) {
                                    onDoubleTap(second.position)
                                    // 吞掉第二次按下的剩余事件
                                    while (true) {
                                        val e = awaitPointerEvent()
                                        e.changes.forEach { it.consume() }
                                        if (e.changes.none { it.pressed }) break
                                    }
                                } else if (System.currentTimeMillis() - lastSwipeAt > 350) {
                                    onCenterTap()
                                }
                            }
                        }
                    }
                    dragX = 0f
                }
            }
    ) {
        // ── 照片层(带缩放/拖拽变换 + 切图过渡)──
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale; scaleY = scale
                translationX = offset.x + dragX * 0.35f
                translationY = offset.y
            },
            contentAlignment = Alignment.Center
        ) {
            back?.let { b ->
                AsyncImage(b.uri, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            }
            front?.let { f ->
                AsyncImage(
                    model = f.uri,
                    contentDescription = f.name,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        if (back == null) {
                            alpha = 1f
                        } else {
                            val t = 1f - trans.value
                            alpha = trans.value
                            when (lib.transition) {
                                "slide" -> translationX = 22.dp.toPx() * t
                                "fade" -> { val s = 0.965f + 0.035f * trans.value; scaleX = s; scaleY = s }
                            }
                        }
                    },
                    contentScale = ContentScale.Fit,
                    onSuccess = { if (front?.id == f.id) frontReady = true },
                    onError = { if (front?.id == f.id) frontReady = true },
                )
                // 放大查看时叠一层高分辨率解码(默认只解到屏幕尺寸,放大会糊)
                if (scale > 1f && back == null) {
                    AsyncImage(
                        model = remember(f.uri) { ImageRequest.Builder(context).data(f.uri).size(ZOOM_DECODE_PX).build() },
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                }
            }
        }

        // ── 扫描中 / 空状态 ──
        if (!lib.loaded) {
            Text(
                "正在读取相册…", color = DimText, fontSize = 12.sp, fontFamily = PlexMono,
                modifier = Modifier.align(Alignment.Center)
            )
        } else if (pool.isEmpty()) {
            EmptyState(lib, onDrawer, onPickPhotos)
        }

        // 空范围时一直显示控制栏:让人看得到当前是哪个范围
        val showBars = !zen || (lib.loaded && pool.isEmpty())

        // ── 顶栏 ──
        AnimatedVisibility(
            visible = showBars, enter = fadeIn(tween(200)), exit = fadeOut(tween(250)),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Row(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)))
                    .swallowDown { introArmed = false }
                    .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(start = 8.dp, end = 18.dp, top = 4.dp, bottom = 22.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 范围名:点按打开抽屉换范围
                Row(
                    Modifier.weight(1f, fill = false).clip8().clickable { onDrawer() }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val blink = rememberInfiniteTransition(label = "blink")
                    val dotA by blink.animateFloat(
                        initialValue = 1f, targetValue = 0.25f,
                        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "dot"
                    )
                    Box(Modifier.size(6.dp).background(
                        when {
                            lib.playing && !lib.paused -> Safelight.copy(alpha = dotA)   // 放映中:呼吸
                            lib.playing -> Safelight.copy(alpha = 0.45f)                 // 暂停:实心暗红
                            else -> DimText
                        },
                        RoundedCornerShape(3.dp)
                    ))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        lib.scopeName(), color = Color(0xFFDDDDDD), fontSize = 12.sp,
                        fontFamily = PlexMono, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    if (lib.playing) {
                        Text(
                            if (lib.paused) "  · 已暂停" else "  · 放映中",
                            color = if (lib.paused) DimText else Safelight, fontSize = 11.sp,
                            fontFamily = PlexMono, maxLines = 1
                        )
                    }
                }
                Text(
                    counterText(lib, pool.size),
                    color = Color(0xFF999999), fontSize = 11.sp, fontFamily = PlexMono, letterSpacing = 0.08.em
                )
            }
        }

        // ── 信息角标(沉浸时仍显示) ──
        if (lib.caption && current != null) {
            val cp = current!!
            Text(
                "${fmtDate(cp.dateTaken)} · ${cp.name}",
                color = Paper.copy(alpha = 0.8f),
                fontSize = 10.sp, fontFamily = PlexMono,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = androidx.compose.ui.text.TextStyle(
                    shadow = androidx.compose.ui.graphics.Shadow(Color.Black, blurRadius = 8f)
                ),
                modifier = Modifier.align(Alignment.BottomStart)
                    .padding(start = 18.dp, end = 18.dp, bottom = 84.dp + navPad)
            )
        }

        // ── 底栏 ──
        AnimatedVisibility(
            visible = showBars, enter = fadeIn(tween(200)), exit = fadeOut(tween(250)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Row(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))))
                    .swallowDown { introArmed = false }
                    .padding(top = 22.dp)
                    .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconBtn(Icons.Filled.Menu, "打开抽屉") { onDrawer() }
                val has = current != null
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    HeartBtn(faved = has && current!!.id in lib.favs, enabled = has) {
                        current?.let {
                            lib.toggleFav(it.id)
                            toast(if (it.id in lib.favs) "$HEART 已加入收藏" else "已取消收藏", null, null)
                        }
                    }
                    IconBtn(Icons.Filled.Info, "图片信息", enabled = has) { onExif() }
                    IconBtn(Icons.Filled.Delete, "移入回收站", enabled = has) { onTrash() }
                }
                // 放映钮:三态 ▶ 开始 / ⏸ 放映中 / ▶ 暂停中(再点恢复)
                IconBtn(
                    if (lib.playing && !lib.paused) PauseIcon else Icons.Filled.PlayArrow,
                    when {
                        !lib.playing -> "开始放映"
                        lib.paused -> "恢复放映"
                        else -> "暂停放映"
                    },
                    tint = Safelight,
                    enabled = pool.isNotEmpty() || lib.playing,
                ) {
                    when {
                        !lib.playing -> {
                            if (!lib.startPlay()) toast("这个范围没有照片", null, null)
                            else toast("◍ 随机幻灯片 · ${lib.scopeName()} ${lib.queue.size} 张", null, null)
                        }
                        lib.paused -> { lib.togglePause(); onZen(true) }   // 恢复 + 收起面板
                        else -> lib.togglePause()
                    }
                }
            }
        }

        // ── 进度细线(垫在导航条安全区上方)──
        if (lib.playing && lib.edgebar) {
            Box(
                Modifier.align(Alignment.BottomStart)
                    .padding(bottom = navPad)
                    .fillMaxWidth(prog.value)
                    .height(2.dp)
                    .background(if (lib.paused) Color(0x40FFFFFF) else Safelight.copy(alpha = 0.55f))
            )
        }
    }
}

private fun counterText(lib: Library, poolSize: Int): String {
    val total = if (lib.playing) lib.queue.size else poolSize
    if (total == 0) return "00 / 00"
    val cur = (if (lib.playing) lib.qp else lib.idx.coerceIn(0, total - 1)) + 1
    return "%02d / %02d".format(cur, total)
}

internal fun fmtDate(ts: Long): String =
    if (ts <= 0) "—" else SimpleDateFormat("yyyy:MM:dd HH:mm", Locale.getDefault()).format(Date(ts))

/** 无边框图标按钮:48dp 触摸区,矢量图标居中;不可用时变暗且不响应 */
@Composable
private fun IconBtn(
    icon: ImageVector,
    contentDesc: String,
    tint: Color = Paper.copy(alpha = 0.85f),
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(48.dp).clip8(24).clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = contentDesc },
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = if (enabled) tint else tint.copy(alpha = 0.3f), modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun HeartBtn(faved: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val pop = remember { Animatable(1f) }
    var popTick by remember { mutableStateOf(0) }   // 只在点按时心跳,翻页到已收藏图不触发
    LaunchedEffect(popTick) {
        if (popTick > 0) {
            pop.animateTo(1.35f, tween(120, easing = FastOutSlowInEasing))
            pop.animateTo(0.92f, tween(90))
            pop.animateTo(1f, tween(90))
        }
    }
    Box(
        Modifier.size(48.dp).clip8(24).clickable(enabled = enabled) { if (!faved) popTick++; onClick() }
            .semantics { contentDescription = if (faved) "取消收藏" else "收藏" },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            if (faved) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
            contentDescription = null,
            tint = when { !enabled -> Paper.copy(alpha = 0.25f); faved -> Safelight; else -> Paper.copy(alpha = 0.85f) },
            modifier = Modifier.size(22.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }
        )
    }
}

/** 空状态:相册为空 / 收藏为空 / 范围无照片 */
@Composable
private fun EmptyState(lib: Library, onDrawer: () -> Unit, onPickPhotos: (() -> Unit)?) {
    val noPhotos = lib.photos.isEmpty()
    val fav = lib.scope == "fav"
    val pick = noPhotos && onPickPhotos != null
    val (title, body, btn) = when {
        pick -> Triple("还没选可以看的照片", "你只允许了访问部分照片,但一张都还没选", "选择照片")
        noPhotos -> Triple("相册里还没有照片", "拍几张照片或存几张图片后再回来看看", null)
        fav -> Triple("收藏还是空的", "看图时点 $HEART 收藏喜欢的照片\n收藏夹本身就是一个随机范围", "回全库看看")
        else -> Triple("这个范围没有照片", "换个文件夹,或在抽屉里恢复隐藏的文件夹", "打开抽屉")
    }
    Box(
        Modifier.fillMaxSize().background(ztBg(lib.theme)).padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("◌", color = Color(0xFF45454E), fontSize = 32.sp)
            Spacer(Modifier.height(10.dp))
            Text(title, color = Paper, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif)
            Spacer(Modifier.height(8.dp))
            Text(body, color = DimText, fontSize = 12.sp, textAlign = TextAlign.Center, lineHeight = 20.sp)
            if (btn != null) {
                Spacer(Modifier.height(18.dp))
                Box(
                    Modifier.clip8(999).border(1.dp, Safelight, RoundedCornerShape(999.dp))
                        .clickable {
                            when {
                                pick -> onPickPhotos?.invoke()
                                fav -> lib.setScope("all")
                                else -> onDrawer()
                            }
                        }
                        .padding(horizontal = 22.dp, vertical = 9.dp)
                ) {
                    Text(btn, color = Safelight, fontSize = 13.sp)
                }
            }
        }
    }
}