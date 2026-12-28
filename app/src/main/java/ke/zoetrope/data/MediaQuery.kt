package ke.zoetrope.data

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore

/** MediaStore 扫描(只查图片,视频天然排除) */
internal fun queryImages(context: Context): List<Photo> {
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
