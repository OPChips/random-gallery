@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ke.zoetrope

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import ke.zoetrope.data.Library
import ke.zoetrope.data.Prefs
import ke.zoetrope.data.SKeys
import ke.zoetrope.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // 全面屏:内容画到系统栏后面,系统栏透明 + 亮色图标(暗房底)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent { ZtTheme { ZoetropeApp() } }
    }
}

/** 遮罩层状态 */
private enum class Overlay { None, Drawer, Grid, Settings, Exif }

/** 照片权限:无 / 仅部分(Android 14+ 选择的照片)/ 全部 */
private enum class Access { None, Partial, Full }

@Composable
fun ZoetropeApp() {
    val activity = LocalContext.current as Activity
    val prefs = remember { Prefs(activity) }
    val lib = remember { Library(activity, prefs) }
    val scope = rememberCoroutineScope()

    // ── 权限 ──
    fun access(): Access {
        fun has(p: String) = ContextCompat.checkSelfPermission(activity, p) == PackageManager.PERMISSION_GRANTED
        return when {
            Build.VERSION.SDK_INT >= 33 && has(Manifest.permission.READ_MEDIA_IMAGES) -> Access.Full
            Build.VERSION.SDK_INT < 33 && has(Manifest.permission.READ_EXTERNAL_STORAGE) -> Access.Full
            // Android 14+「仅允许所选照片」:READ_MEDIA_IMAGES 为拒绝,但这个权限为允许
            Build.VERSION.SDK_INT >= 34 && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> Access.Partial
            else -> Access.None
        }
    }

    var acc by remember { mutableStateOf(access()) }
    val granted = acc != Access.None
    var denied by remember { mutableStateOf(false) }
    var askedOnce by remember { mutableStateOf(prefs.getBool(SKeys.PERM_ASKED, false)) }

    // ── toast(先声明,供扫描/回收站等回调使用)──
    var toastMsg by remember { mutableStateOf<String?>(null) }
    var toastActLabel by remember { mutableStateOf<String?>(null) }
    var toastAct by remember { mutableStateOf<(() -> Unit)?>(null) }
    var toastSeq by remember { mutableStateOf(0) }
    var toastJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun toast(msg: String, actLabel: String?, act: (() -> Unit)?) {
        toastMsg = msg; toastActLabel = actLabel; toastAct = act; toastSeq++
        toastJob?.cancel()
        toastJob = scope.launch {
            delay(if (actLabel != null) 6000L else 2000L)
            toastMsg = null; toastActLabel = null; toastAct = null
        }
    }
    val toastFn: ToastFn = { m, l, a -> toast(m, l, a) }

    fun openAppSettings() {
        activity.startActivity(
            Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", activity.packageName, null)
            )
        )
    }

    var started by remember { mutableStateOf(false) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        val before = acc
        acc = access()
        denied = acc == Access.None
        askedOnce = true
        prefs.putBool(SKeys.PERM_ASKED, true)
        if (acc == Access.Partial) {
            toast("只授权了部分照片 · 随机池只含已选的", "去设置") { openAppSettings() }
        }
        // 已在看图(部分授权重新选图)→ 立刻重扫
        if (started && before != Access.None) scope.launch { lib.scan() }
    }

    fun requestPerm() {
        if (Build.VERSION.SDK_INT >= 34) {
            permLauncher.launch(arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            ))
        } else if (Build.VERSION.SDK_INT >= 33) {
            permLauncher.launch(arrayOf(Manifest.permission.READ_MEDIA_IMAGES))
        } else {
            @Suppress("DEPRECATION")
            permLauncher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE))
        }
    }

    // 回到前台:重查权限(可能去系统设置改过)+ 重扫相册(可能新拍/删了照片)
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        var firstResume = true
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                acc = access()
                if (acc != Access.None) denied = false
                if (!firstResume && started && acc != Access.None) scope.launch { lib.scan() }
                firstResume = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    // ── 扫描 + 启动逻辑(授权后一次)──
    LaunchedEffect(granted) {
        if (!granted || started) return@LaunchedEffect
        started = true
        lib.scan()
        val pool = lib.pool()
        when (lib.startup) {
            "random" -> lib.setIdx(if (pool.isEmpty()) 0 else Random.nextInt(pool.size))
            "newest" -> {
                // 最新一张 = 全库最新;当前范围里没有它就切回全库
                val newest = lib.photos.firstOrNull { it.bucketId !in lib.hidden && it.id !in lib.ignored }
                if (newest != null) {
                    if (pool.none { it.id == newest.id }) lib.setScope("all")
                    lib.jumpTo(newest)
                }
            }
            "fixed" -> {
                val fb = lib.fixedBucket
                val ok = fb.isNotEmpty() && fb !in lib.hidden && lib.photos.any { it.bucketId == fb && it.id !in lib.ignored }
                if (ok) {
                    lib.setScope("bucket:$fb")
                    val p2 = lib.pool()
                    lib.setIdx(if (p2.isEmpty()) 0 else Random.nextInt(p2.size))
                } else lib.setIdx(if (pool.isEmpty()) 0 else Random.nextInt(pool.size))
            }
            else -> { // last;首次启动没有「上次」→ 随机一张
                val last = lib.lastPhotoId()
                val at = pool.indexOfFirst { it.id == last }
                lib.setIdx(if (at >= 0) at else if (pool.isEmpty()) 0 else Random.nextInt(pool.size))
            }
        }
        if (lib.autoplay) lib.startPlay(auto = true)
    }

    // ── 遮罩层 ──
    var overlay by remember { mutableStateOf(Overlay.None) }
    var gridBucket by remember { mutableStateOf("") }
    var zen by remember { mutableStateOf(false) }   // 启动先亮控制栏,Viewer 里 2.5s 后自动收起

    // ── 面板交互暂停:放映中打开面板即手动暂停,关闭后保持暂停,由用户决定是否继续 ──
    fun openOverlay(o: Overlay) { lib.pauseManual(); overlay = o }
    fun closeOverlay() { overlay = Overlay.None }

    // ── 沉浸:看图且控制收起时隐藏系统栏(从边缘滑动可临时呼出)──
    val view = LocalView.current
    val immersive = granted && overlay == Overlay.None && zen && lib.pool().isNotEmpty()
    LaunchedEffect(immersive) {
        val ctl = WindowCompat.getInsetsController(activity.window, view)
        ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (immersive) ctl.hide(WindowInsetsCompat.Type.systemBars())
        else ctl.show(WindowInsetsCompat.Type.systemBars())
    }

    // ── 回收站(删除 + 撤销)──
    var pendingTrash by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var pendingUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var untrashIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val untrashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { res ->
        val ids = untrashIds
        untrashIds = emptySet()
        if (res.resultCode == Activity.RESULT_OK) {
            scope.launch {
                lib.scan()
                // 撤销 = 回到放回的那张(看图态)
                if (!lib.playing) lib.pool().firstOrNull { it.id in ids }?.let { lib.jumpTo(it) }
                toast("已撤销 · 照片已放回原处", null, null)
            }
        }
    }
    fun untrash(ids: Set<Long>, uris: List<Uri>) {
        untrashIds = ids
        try {
            val pir = MediaStore.createTrashRequest(activity.contentResolver, uris, false)
            untrashLauncher.launch(IntentSenderRequest.Builder(pir.intentSender).build())
        } catch (e: Exception) {
            toast("撤销失败 · 可在系统相册的回收站恢复", null, null)
        }
    }
    val trashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { res ->
        val ids = pendingTrash
        val uris = pendingUris
        pendingTrash = emptySet(); pendingUris = emptyList()
        if (res.resultCode == Activity.RESULT_OK && ids.isNotEmpty()) {
            lib.removeIds(ids)
            val n = ids.size
            toast(if (n == 1) "已移入回收站" else "$n 张已移入回收站", "撤销") { untrash(ids, uris) }
        }
    }
    fun trash(ids: Set<Long>) {
        if (ids.isEmpty()) return
        try {
            val byId = lib.photos.associateBy { it.id }
            val uris = ids.mapNotNull { byId[it]?.uri }
            if (uris.isEmpty()) return
            pendingTrash = ids; pendingUris = uris
            val pir = MediaStore.createTrashRequest(activity.contentResolver, uris, true)
            trashLauncher.launch(IntentSenderRequest.Builder(pir.intentSender).build())
        } catch (e: Exception) {
            toast("删除失败:${e.message ?: "未知错误"}", null, null)
        }
    }

    // ── 返回键:遮罩 → 幻灯片 → 退出 ──
    BackHandler(enabled = lib.playing && overlay == Overlay.None) { lib.stopPlay(); zen = false }
    BackHandler(enabled = overlay != Overlay.None) { closeOverlay() }

    // ── 根画面 ──
    Box(Modifier.fillMaxSize().background(FilmBlack)) {
        if (!granted) {
            PermScreen(
                denied = askedOnce && denied,
                onGrant = {
                    // 系统还肯再弹窗(只拒绝过一次)→ 直接再问;已被「不再询问」→ 跳系统应用设置
                    val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
                        else Manifest.permission.READ_EXTERNAL_STORAGE
                    if (askedOnce && denied && !activity.shouldShowRequestPermissionRationale(perm)) openAppSettings()
                    else requestPerm()
                },
                onSkip = {
                    askedOnce = true
                    prefs.putBool(SKeys.PERM_ASKED, true)
                    denied = true
                }
            )
        } else {
            // 主看图器
            ViewerScreen(
                lib = lib,
                toast = toastFn,
                zen = zen,
                onZen = { zen = it },
                onDrawer = { openOverlay(Overlay.Drawer) },
                onExif = { openOverlay(Overlay.Exif) },
                onTrash = { lib.pauseManual(); lib.current()?.let { trash(setOf(it.id)) } },
                onPickPhotos = if (acc == Access.Partial) ({ requestPerm() }) else null,
            )

            // 抽屉:遮罩淡入 + 面板左滑入
            AnimatedVisibility(
                visible = overlay == Overlay.Drawer,
                enter = fadeIn(tween(240)), exit = fadeOut(tween(220)),
            ) {
                Box(
                    Modifier.fillMaxSize().background(Color(0x8C000000)).clickableNoRipple { closeOverlay() }
                )
            }
            AnimatedVisibility(
                visible = overlay == Overlay.Drawer,
                enter = slideInHorizontally(initialOffsetX = { -it }, animationSpec = tween(320)),
                exit = slideOutHorizontally(targetOffsetX = { -it }, animationSpec = tween(260)),
            ) {
                DrawerPanel(
                    lib = lib,
                    toast = toastFn,
                    onClose = { closeOverlay() },
                    onOpenGrid = { b -> gridBucket = b; overlay = Overlay.Grid },
                    onOpenSettings = { overlay = Overlay.Settings },
                )
            }

            // 印样网格(自下而上滑入)
            AnimatedVisibility(
                visible = overlay == Overlay.Grid,
                enter = slideInVertically(initialOffsetY = { it }, animationSpec = tween(320)) + fadeIn(tween(200)),
                exit = slideOutVertically(targetOffsetY = { it }, animationSpec = tween(260)) + fadeOut(tween(200)),
            ) {
                val bucket = gridBucket
                ContactSheet(
                    lib = lib,
                    bucketId = bucket,
                    toast = toastFn,
                    onOpenPhoto = { p ->
                        lib.setScope("bucket:$bucket")
                        lib.jumpTo(p)
                        closeOverlay()
                    },
                    onTrash = { ids -> trash(ids) },
                    onHideFolder = {
                        val name = lib.photos.firstOrNull { it.bucketId == bucket }?.bucketName ?: "文件夹"
                        val wasScope = lib.scope == "bucket:$bucket"
                        lib.setHidden(bucket, true)
                        if (wasScope) lib.setScope("all")
                        closeOverlay()
                        toast("已隐藏「$name」· 不进随机池", "撤销") {
                            lib.setHidden(bucket, false)
                            if (wasScope) lib.setScope("bucket:$bucket")
                        }
                    },
                    onClose = { closeOverlay() },
                )
            }

            // 底部面板:设置 / EXIF(遮罩淡入 + 面板上滑)
            val sheetOpen = overlay == Overlay.Settings || overlay == Overlay.Exif
            AnimatedVisibility(visible = sheetOpen, enter = fadeIn(tween(220)), exit = fadeOut(tween(200))) {
                Box(Modifier.fillMaxSize().background(Color(0x73000000)).clickableNoRipple { closeOverlay() })
            }
            var lastSheet by remember { mutableStateOf(Overlay.Settings) }
            if (sheetOpen) lastSheet = overlay
            AnimatedVisibility(
                visible = sheetOpen,
                enter = slideInVertically(initialOffsetY = { it }, animationSpec = tween(300)),
                exit = slideOutVertically(targetOffsetY = { it }, animationSpec = tween(240)),
            ) {
                if (lastSheet == Overlay.Settings) {
                    SettingsSheet(
                        lib = lib,
                        toast = toastFn,
                        partialAccess = acc == Access.Partial,
                        onManagePhotos = { requestPerm() },
                        onClose = { closeOverlay() }
                    )
                } else {
                    val cur = remember { lib.current() }
                    if (cur != null) {
                        ExifSheet(photo = cur, isFav = cur.id in lib.favs, onClose = { closeOverlay() })
                    }
                }
            }
        }

        // ── toast ──
        toastMsg?.let { m ->
            ToastBar(
                msg = m,
                seq = toastSeq,
                actLabel = toastActLabel,
                // 抽屉/印样打开时顶部是列表标题与操作栏,提示改到底部,别挡住内容
                bottom = overlay == Overlay.Drawer || overlay == Overlay.Grid,
                onAct = {
                    val a = toastAct
                    toastJob?.cancel()
                    toastMsg = null; toastActLabel = null; toastAct = null
                    a?.invoke()
                }
            )
        }
    }
}

/** toast:红左边条 + 可选动作(撤销等),与设计稿一致;默认顶部下拉,bottom = 底部上浮 */
@Composable
private fun ToastBar(msg: String, seq: Int, actLabel: String?, bottom: Boolean, onAct: () -> Unit) {
    val anim = remember { Animatable(0f) }
    LaunchedEffect(seq) { anim.snapTo(0f); anim.animateTo(1f, tween(200)) }
    Box(Modifier.fillMaxSize(), contentAlignment = if (bottom) Alignment.BottomCenter else Alignment.TopCenter) {
        Row(
            Modifier
                .then(
                    if (bottom) Modifier.windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
                        .padding(bottom = 76.dp, start = 24.dp, end = 24.dp)
                    else Modifier.windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
                        .padding(top = 64.dp, start = 24.dp, end = 24.dp)
                )
                .graphicsLayer {
                    alpha = anim.value
                    translationY = (1f - anim.value) * (if (bottom) 14.dp.toPx() else -14.dp.toPx())
                }
                .background(Safelight, RoundedCornerShape(10.dp)),   // 红底,左侧露出 3dp 作红条
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                Modifier.padding(start = 3.dp)
                    .background(ToastBg, RoundedCornerShape(topEnd = 10.dp, bottomEnd = 10.dp))
                    .then(if (actLabel != null) Modifier.clickableNoRipple { onAct() } else Modifier)
                    .padding(start = 14.dp, end = if (actLabel != null) 6.dp else 16.dp, top = 9.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    msg, color = Paper, fontSize = 12.sp, fontFamily = PlexMono,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (actLabel != null) {
                    Spacer(Modifier.width(10.dp))
                    Box(
                        Modifier.background(Color(0x22FF4B2E), RoundedCornerShape(999.dp))
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        Text(actLabel, color = Safelight, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.then(
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onClick
        )
    )