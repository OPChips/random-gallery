package ke.zoetrope.data

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * 全库状态:MediaStore 索引、随机池、洗牌队列、收藏/隐藏/忽略、设置镜像。
 * 对应设计稿原型的 S 对象 + pool() + 幻灯片逻辑。
 */
class Library(private val context: Context, private val prefs: Prefs) {

    var photos by mutableStateOf<List<Photo>>(emptyList()); private set
    var loaded by mutableStateOf(false); private set

    // ── 随机池治理 ──
    var favs by mutableStateOf(prefs.getStringSet(SKeys.FAVS).mapNotNull { it.toLongOrNull() }.toSet()); private set
    var hidden by mutableStateOf(prefs.getStringSet(SKeys.HIDDEN)); private set
    var ignored by mutableStateOf(prefs.getStringSet(SKeys.IGNORED).mapNotNull { it.toLongOrNull() }.toSet()); private set

    // ── 最近浏览的文件夹(MRU 在前,持久化;只在切到某文件夹范围时记录)──
    var recentBuckets by mutableStateOf(
        prefs.getString(SKeys.RECENT_FOLDERS, "").split(',').filter { it.isNotEmpty() }
    ); private set

    private fun recordBucketVisit(bucketId: String) {
        recentBuckets = (listOf(bucketId) + recentBuckets.filter { it != bucketId }).take(20)
        prefs.putString(SKeys.RECENT_FOLDERS, recentBuckets.joinToString(","))
    }

    // ── 设置(镜像 prefs)──
    var startup by mutableStateOf(prefs.getString(SKeys.STARTUP, "last")); private set
    var autoplay by mutableStateOf(prefs.getBool(SKeys.AUTOPLAY, false)); private set
    var loop by mutableStateOf(prefs.getString(SKeys.LOOP, "reshuffle")); private set
    var transition by mutableStateOf(prefs.getString(SKeys.TRANSITION, "fade")); private set
    var caption by mutableStateOf(prefs.getBool(SKeys.CAPTION, false)); private set
    var edgebar by mutableStateOf(prefs.getBool(SKeys.EDGEBAR, true)); private set
    var theme by mutableStateOf(prefs.getString(SKeys.THEME, "system")); private set
    var fixedBucket by mutableStateOf(prefs.getString(SKeys.FIXED_BUCKET, "")); private set

    // ── 放映参数(跨启动记忆)──
    var scope by mutableStateOf(prefs.getString(SKeys.SCOPE, "all")); private set
    var speed by mutableStateOf(migrateSpeed(prefs.getFloat(SKeys.SPEED, 3f))); private set

    /** 旧档位(2/12/20 等)迁移到最近的三档(3/5/10)并回写 */
    private fun migrateSpeed(raw: Float): Float {
        val v = when { raw <= 4f -> 3f; raw <= 7f -> 5f; else -> 10f }
        if (v != raw) prefs.putFloat(SKeys.SPEED, v)
        return v
    }

    // ── 播放状态 ──
    var playing by mutableStateOf(false); private set
    var paused by mutableStateOf(false); private set
    var autoPaused by mutableStateOf(false); private set   // true = 放映中因交互自动暂停(非用户手动)
    var pendingAuto by mutableStateOf(false)
    var queue by mutableStateOf<List<Photo>>(emptyList()); private set
    var qp by mutableStateOf(0); private set
    var round by mutableStateOf(1); private set
    /** 「播完一轮 = 停止」自然结束的次数(UI 据此弹出控制并提示) */
    var finished by mutableStateOf(0); private set
    var finishedCount = 0; private set
    var idx by mutableStateOf(0); private set   // 非播放时在 pool() 中的位置

    // ── 设置写入(@JvmName 避免与 private set 生成的字节码 setter 撞名)──
    @JvmName("applyStartup") fun setStartup(v: String) { startup = v; prefs.putString(SKeys.STARTUP, v) }
    @JvmName("applyAutoplay") fun setAutoplay(v: Boolean) { autoplay = v; prefs.putBool(SKeys.AUTOPLAY, v) }
    @JvmName("applyLoop") fun setLoop(v: String) { loop = v; prefs.putString(SKeys.LOOP, v) }
    @JvmName("applyTransition") fun setTransition(v: String) { transition = v; prefs.putString(SKeys.TRANSITION, v) }
    @JvmName("applyCaption") fun setCaption(v: Boolean) { caption = v; prefs.putBool(SKeys.CAPTION, v) }
    @JvmName("applyEdgebar") fun setEdgebar(v: Boolean) { edgebar = v; prefs.putBool(SKeys.EDGEBAR, v) }
    @JvmName("applyTheme") fun setTheme(v: String) { theme = v; prefs.putString(SKeys.THEME, v) }
    @JvmName("applySpeed") fun setSpeed(v: Float) { speed = v; prefs.putFloat(SKeys.SPEED, v) }
    @JvmName("applyFixedBucket") fun setFixedBucket(b: String) { fixedBucket = b; prefs.putString(SKeys.FIXED_BUCKET, b) }

    // ── 随机池(派生状态缓存:photos/hidden/ignored/favs/scope 任一变化才重算,1–5 万张不每帧过滤)──
    private val poolState = derivedStateOf {
        val h = hidden; val ig = ignored; val sc = scope
        var l = photos.filter { it.bucketId !in h && it.id !in ig }
        when {
            sc == "fav" -> { val f = favs; l = l.filter { it.id in f } }
            sc.startsWith("bucket:") -> {
                val b = sc.removePrefix("bucket:")
                l = l.filter { it.bucketId == b }
            }
        }
        l
    }

    /** 随机池:全库 - 隐藏夹 - 忽略单张,再按范围过滤 */
    fun pool(): List<Photo> = poolState.value

    /** 未隐藏、未忽略的全部照片数(抽屉「全库」计数,与随机池口径一致) */
    fun visibleCount(): Int = photos.count { it.bucketId !in hidden && it.id !in ignored }
    /** 仍存在的收藏数(外部删掉的照片不计) */
    fun favCount(): Int = photos.count { it.id in favs && it.bucketId !in hidden && it.id !in ignored }

    // ── 治理操作 ──
    fun toggleFav(id: Long) {
        favs = if (id in favs) favs - id else favs + id
        prefs.putStringSet(SKeys.FAVS, favs.map { it.toString() }.toSet())
        // 收藏范围里取消收藏:当前张移出池,看图态指针钳制
        if (!playing) clampIdx()
    }

    fun setHidden(bucket: String, value: Boolean) {
        val cur = current()
        hidden = if (value) hidden + bucket else hidden - bucket
        prefs.putStringSet(SKeys.HIDDEN, hidden)
        if (value) dropFromQueue(photos.filter { it.bucketId == bucket }.map { it.id }.toSet())
        if (!playing) restoreIdx(cur)
    }

    fun setIgnored(id: Long, value: Boolean) {
        val cur = current()
        ignored = if (value) ignored + id else ignored - id
        prefs.putStringSet(SKeys.IGNORED, ignored.map { it.toString() }.toSet())
        if (value) dropFromQueue(setOf(id))
        if (!playing) {
            // 恢复显示时留在原地;忽略当前张时指针留在原位 = 自然落到下一张
            if (value && cur?.id == id) clampIdx() else restoreIdx(cur)
        }
    }

    // ── MediaStore 扫描(只查图片,视频天然排除)──
    suspend fun scan() {
        val list = withContext(Dispatchers.IO) { query() }
        // 查询完成后再取当前张:多次扫描并发(onResume + 撤销回调)时,
        // 不会用查询前的旧位置覆盖期间发生的跳转
        val cur = if (loaded) current() else null
        photos = list
        loaded = true
        // 记住的文件夹范围已经不存在(外部删了 / 部分授权看不到)→ 回全库,别对着空画面
        if (!playing && scope.startsWith("bucket:")) {
            val b = scope.removePrefix("bucket:")
            if (list.none { it.bucketId == b }) { scope = "all"; prefs.putString(SKeys.SCOPE, "all"); idx = 0 }
        }
        // 回收站/外部删除的照片同步清掉;收藏与忽略里不存在的 id 保留(可能只是暂时被部分授权挡住)
        if (playing) {
            val alive = list.mapTo(HashSet()) { it.id }
            dropFromQueue(queue.filter { it.id !in alive }.map { it.id }.toSet())
        } else restoreIdx(cur)
    }

    private fun query(): List<Photo> {
        val list = ArrayList<Photo>()
        val proj = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATA,
            MediaStore.Images.Media.BUCKET_ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.ORIENTATION,
            MediaStore.Images.Media.SIZE,
        )
        try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, proj, null, null, null
            )?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val iPath = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATA)
                val iBucket = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_ID)
                val iBucketName = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val iTaken = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
                val iAdded = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                val iModified = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
                val iW = c.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
                val iH = c.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
                val iOri = c.getColumnIndexOrThrow(MediaStore.Images.Media.ORIENTATION)
                val iSize = c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
                while (c.moveToNext()) {
                    val id = c.getLong(iId)
                    // 拍摄时间缺失(截图/下载图常见)→ 依次回退到添加时间、修改时间
                    val taken = when {
                        !c.isNull(iTaken) && c.getLong(iTaken) > 0 -> c.getLong(iTaken)
                        !c.isNull(iAdded) && c.getLong(iAdded) > 0 -> c.getLong(iAdded) * 1000L
                        else -> c.getLong(iModified) * 1000L
                    }
                    val rot = if (c.isNull(iOri)) 0 else c.getInt(iOri)
                    val w = c.getInt(iW); val h = c.getInt(iH)
                    val path = c.getString(iPath) ?: ""
                    list.add(Photo(
                        id = id,
                        uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id),
                        name = c.getString(iName) ?: path.substringAfterLast('/'),
                        path = path,
                        bucketId = c.getString(iBucket) ?: "0",
                        bucketName = c.getString(iBucketName) ?: "未命名",
                        dateTaken = taken,
                        // 竖拍照片 MediaStore 记的是传感器方向,按 EXIF 旋转交换宽高
                        width = if (rot == 90 || rot == 270) h else w,
                        height = if (rot == 90 || rot == 270) w else h,
                        size = c.getLong(iSize),
                    ))
                }
            }
        } catch (_: Exception) { }
        // 统一按「有效拍摄时间」倒序(SQL 按 DATE_TAKEN 排时空值会沉底,导致「最新一张」不准)
        list.sortByDescending { it.dateTaken }
        return list
    }

    /** 移入回收站成功后的本地同步 */
    fun removeIds(ids: Set<Long>) {
        val cur = current()
        photos = photos.filter { it.id !in ids }
        favs = favs - ids
        ignored = ignored - ids
        prefs.putStringSet(SKeys.FAVS, favs.map { it.toString() }.toSet())
        prefs.putStringSet(SKeys.IGNORED, ignored.map { it.toString() }.toSet())
        if (playing) dropFromQueue(ids)
        else if (cur != null && cur.id in ids) clampIdx()   // 删的是当前张:留在原位 = 落到下一张
        else restoreIdx(cur)
    }

    fun folders(): List<Folder> =
        photos.groupBy { it.bucketId }
            .map { (id, ps) ->
                val cover = ps.first()
                Folder(id, cover.bucketName, cover, ps.size, shortDir(cover.path))
            }
            .sortedByDescending { it.count }

    /** /storage/emulated/0/DCIM/Camera/x.jpg → DCIM/Camera */
    private fun shortDir(path: String): String =
        path.substringBeforeLast('/', "")
            .removePrefix("/storage/emulated/0/")
            .removePrefix("/storage/emulated/0")

    fun current(): Photo? {
        if (playing) return queue.getOrNull(qp)
        val p = pool()
        if (p.isEmpty()) return null
        return p[idx.coerceIn(0, p.size - 1)]
    }

    private fun clampIdx() { idx = idx.coerceIn(0, (pool().size - 1).coerceAtLeast(0)) }

    /** 池变化后把看图指针重新对准原来那张;找不到则钳制 */
    private fun restoreIdx(cur: Photo?) {
        val at = if (cur == null) -1 else pool().indexOfFirst { it.id == cur.id }
        if (at >= 0) idx = at else clampIdx()
    }

    /** 放映中把若干张移出队列,保持当前进度(不整轮重洗) */
    private fun dropFromQueue(ids: Set<Long>) {
        if (!playing || ids.isEmpty()) return
        val before = queue
        val removedBefore = before.take(qp).count { it.id in ids }
        val q = before.filter { it.id !in ids }
        if (q.size == before.size) return
        queue = q
        qp = (qp - removedBefore).coerceAtLeast(0)
        if (qp >= q.size) {
            // 当前轮已走完或被删空
            if (pool().isEmpty()) stopPlay()
            else if (loop == "stop" && q.isNotEmpty()) qp = q.size - 1
            else { round++; buildQueue(false) }
        }
    }

    @JvmName("applyIdx")
    fun setIdx(i: Int) { idx = i.coerceIn(0, (pool().size - 1).coerceAtLeast(0)) }

    /** 跳到指定照片(印样点格):放映中则把它放到队首并从它开始计时 */
    fun jumpTo(photo: Photo) {
        val at = pool().indexOfFirst { it.id == photo.id }
        idx = if (at >= 0) at else 0
        if (playing) buildQueue(keepCurrent = true, first = photo)
    }

    fun pageManual(dir: Int) {
        val list = pool(); if (list.isEmpty()) return
        idx = (idx.coerceIn(0, list.size - 1) + dir + list.size) % list.size
    }

    fun scopeName(): String = when (scope) {
        "fav" -> "收藏"
        "all" -> "全库"
        else -> photos.firstOrNull { it.bucketId == scope.removePrefix("bucket:") }?.bucketName ?: "文件夹"
    }

    @JvmName("applyScope")
    fun setScope(s: String) {
        if (s.startsWith("bucket:")) recordBucketVisit(s.removePrefix("bucket:"))
        if (s == scope) return   // 重复点选当前范围:不打乱位置
        scope = s
        prefs.putString(SKeys.SCOPE, s)
        idx = 0
        if (playing) {
            if (pool().isEmpty()) stopPlay() else buildQueue(true)
        }
    }

    /**
     * Fisher-Yates 洗牌。
     * keepCurrent = 切范围时保住当前那张;first = 指定队首;
     * avoid = 新一轮的队首不要与上一轮最后一张相同(避免轮次交接时同图连播)。
     */
    fun buildQueue(keepCurrent: Boolean, first: Photo? = null, avoid: Long? = null) {
        val curId = first?.id ?: if (!keepCurrent) null
            else if (playing) queue.getOrNull(qp)?.id else current()?.id
        val list = pool().toMutableList()
        for (i in list.size - 1 downTo 1) {
            val j = Random.nextInt(i + 1)
            val t = list[i]; list[i] = list[j]; list[j] = t
        }
        if (curId != null) {
            val at = list.indexOfFirst { it.id == curId }
            if (at > 0) { val t = list[0]; list[0] = list[at]; list[at] = t }
        } else if (avoid != null && list.size > 1 && list[0].id == avoid) {
            val j = 1 + Random.nextInt(list.size - 1)
            val t = list[0]; list[0] = list[j]; list[j] = t
        }
        queue = list; qp = 0
        if (keepCurrent || first != null) round = 1
    }

    /** @return false = 当前范围为空(调用方负责 toast) */
    fun startPlay(auto: Boolean = false): Boolean {
        if (pool().isEmpty()) return false
        pendingAuto = auto
        paused = false
        autoPaused = false
        round = 1
        buildQueue(true)   // 幻灯片标准做法:停在当前张,走完一个间隔再随机切
        playing = true
        return true
    }

    /** 停止放映:把放映位置同步回手动指针,画面停在最后看到的那张 */
    fun stopPlay() {
        if (playing) {
            val cur = queue.getOrNull(qp)
            playing = false
            restoreIdx(cur)
        }
        playing = false; paused = false; autoPaused = false
    }

    fun togglePause() { if (playing) { paused = !paused; autoPaused = false } }

    /** 手动暂停:面板按钮/轻点图片走这里,不会自动恢复,需用户再点播放或轻点图片 */
    fun pauseManual() { if (playing && !paused) { paused = true; autoPaused = false } }

    /** 放映中因交互自动暂停(缩放);与手动暂停区分 */
    fun pauseForInteraction() {
        if (playing && !paused) { paused = true; autoPaused = true }
    }
    /** 交互结束自动恢复;手动暂停的不代恢复 */
    fun autoResume() {
        if (autoPaused && playing && paused) paused = false
        autoPaused = false
    }

    /** dir>0 下一张;一轮走完按「播完一轮」设置处理 */
    fun advance(dir: Int) {
        if (!playing) return
        if (dir > 0) {
            val p = qp + 1
            if (p >= queue.size) {
                // 池已被清空(删除/取消收藏)→ 停,不要静默冻结
                if (pool().isEmpty()) { stopPlay(); return }
                if (loop == "stop") { finishedCount = queue.size; stopPlay(); finished++; return }
                round++
                buildQueue(false, avoid = queue.getOrNull(qp)?.id)
                return
            }
            qp = p
        } else {
            qp = (qp - 1).coerceAtLeast(0)
        }
    }

    fun saveLast(photo: Photo?) { if (photo != null) prefs.putLong(SKeys.LAST_PHOTO, photo.id) }
    fun lastPhotoId(): Long = prefs.getLong(SKeys.LAST_PHOTO, -1L)

    /** 一次性提示:第一次调用返回 true 并记下,之后永远 false */
    fun firstTime(key: String): Boolean {
        if (prefs.getBool(key, false)) return false
        prefs.putBool(key, true)
        return true
    }
}
