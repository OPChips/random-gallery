package ke.zoetrope

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ke.zoetrope.data.Library
import ke.zoetrope.data.Prefs
import ke.zoetrope.data.queryImages
import kotlinx.coroutines.launch

/** 界面重建(字体/语言变化等)时保住相册索引、放映队列和待确认的回收站请求 */
class AppViewModel(app: Application) : AndroidViewModel(app) {
    val prefs = Prefs(app)
    val lib = Library(prefs) { queryImages(app) }

    var started = false
        private set

    var pendingTrash: Set<Long> = emptySet()
    var pendingUris: List<Uri> = emptyList()
    var untrashIds: Set<Long> = emptySet()

    /** 授权后的首次扫描 + 启动逻辑,只跑一次 */
    fun start() {
        if (started) return
        started = true
        viewModelScope.launch {
            lib.scan()
            lib.openStartupShot()
            if (lib.autoplay) lib.startPlay(auto = true)
        }
    }

    fun rescan() {
        viewModelScope.launch { lib.scan() }
    }
}
