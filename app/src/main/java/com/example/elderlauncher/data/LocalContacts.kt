package com.example.elderlauncher.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.example.elderlauncher.core.CrashLogger
import java.io.File
import org.json.JSONObject

/**
 * 桌面常用联系人（本地可编辑）：姓名 + 电话 + 头像。
 * 头像以文件形式保存在应用私有目录 avatars/contact_N.jpg，路径固定，
 * 因此 Contact 本身只存姓名与电话；显示时按槽位读取头像文件。
 */
object LocalContacts {
    const val COUNT = 3

    data class Contact(
        val name: String,
        val phone: String
    )

    private fun sp(ctx: Context) = ctx.getSharedPreferences("elder_prefs", Context.MODE_PRIVATE)
    private fun key(i: Int) = "contact_$i"

    private fun json(c: Contact): String = JSONObject().apply {
        put("name", c.name)
        put("phone", c.phone)
    }.toString()

    private fun putContact(editor: SharedPreferences.Editor, i: Int, c: Contact?) {
        if (c != null) editor.putString(key(i), json(c)) else editor.remove(key(i))
    }

    fun get(ctx: Context, i: Int): Contact? {
        val s = sp(ctx).getString(key(i), null) ?: return null
        return try {
            val j = JSONObject(s)
            Contact(
                name = j.optString("name").orEmpty(),
                phone = j.optString("phone").orEmpty()
            )
        } catch (_: Exception) { null }
    }

    /** 同步落盘并返回提交结果：只有写入成功，调用方才继续转正头像，避免「头像已换、记录未写」 */
    @SuppressLint("ApplySharedPref")
    fun set(ctx: Context, i: Int, c: Contact): Boolean {
        if (i !in 0 until COUNT) return false
        return sp(ctx).edit().putString(key(i), json(c)).commit()
    }

    /** 只有记录删除成功才清理头像，避免「记录还在、头像没了」 */
    fun delete(ctx: Context, i: Int): Boolean {
        if (i !in 0 until COUNT) return false
        if (!removeRecord(ctx, i)) return false
        avatarFile(ctx, i).delete()
        discardPendingAvatar(ctx, i)
        avatarCache[i] = null
        return true
    }

    @SuppressLint("ApplySharedPref")
    private fun removeRecord(ctx: Context, i: Int): Boolean =
        sp(ctx).edit().remove(key(i)).commit()

    /**
     * 交换两个槽位（联系人 + 头像），用于设置页的排序。
     * 桌面按槽位 0/1/2 顺序渲染，交换后回到桌面即为新顺序。
     *
     * 原子性：先原子交换头像文件（失败即中止，不吞异常），再用单次 commit 提交两条记录；
     * 若 commit 失败则回滚头像。避免出现「显示甲头像，实际拨打乙号码」的错配。
     */
    @Synchronized
    fun swap(ctx: Context, a: Int, b: Int) {
        if (a == b) return
        val ca = get(ctx, a)
        val cb = get(ctx, b)
        val fa = avatarFile(ctx, a)
        val fb = avatarFile(ctx, b)
        if (!swapAvatarAtomic(fa, fb)) {
            CrashLogger.trace("联系人排序：头像交换失败，已中止本次排序")
            return
        }
        val editor = sp(ctx).edit()
        putContact(editor, a, cb)
        putContact(editor, b, ca)
        if (!editor.commit()) {
            swapAvatarAtomic(fa, fb)
            CrashLogger.trace("联系人排序：记录提交失败，已回滚头像")
            return
        }
        // 头像文件已互换，缓存的位图对应关系失效
        invalidateAvatarCache()
    }

    /**
     * 同目录原子交换两个头像文件：fa → tmp → fb，fb → fa。
     * 任一步失败立即回滚已挪动的文件并返回 false，绝不半途留下错配文件。
     */
    private fun swapAvatarAtomic(fa: File, fb: File): Boolean {
        val hasA = fa.isFile
        val hasB = fb.isFile
        if (!hasA && !hasB) return true
        if (fa.parentFile == null || fb.parentFile != fa.parentFile) return false
        val tmpA = File(fa.parentFile, "${fa.name}.swap.tmp")
        // tmpA 是否仍持有需要保留的 A 头像数据；为 true 时 finally 绝不删除，
        // 避免中途失败或 Error 时把已移入临时文件的头像一并抹掉。
        var tmpAHoldsA = false
        return try {
            if (hasA) {
                if (!moveAtomic(fa, tmpA)) return false
                tmpAHoldsA = true
            }
            if (hasB) {
                if (!moveAtomic(fb, fa)) {
                    if (hasA && moveAtomic(tmpA, fa)) tmpAHoldsA = false
                    return false
                }
            } else if (fa.exists() && !fa.delete()) {
                if (hasA && moveAtomic(tmpA, fa)) tmpAHoldsA = false
                return false
            }
            if (hasA && !moveAtomic(tmpA, fb)) {
                // 第三步失败：B 已在 fa，先放回 fb，再把 A 从 tmpA 放回 fa
                if (hasB) {
                    if (moveAtomic(fa, fb) && moveAtomic(tmpA, fa)) tmpAHoldsA = false
                } else {
                    fa.delete()
                    if (moveAtomic(tmpA, fa)) tmpAHoldsA = false
                }
                return false
            }
            // tmpA 已移走（或从未使用），可安全清理残留
            tmpAHoldsA = false
            true
        } catch (e: Exception) {
            CrashLogger.trace("联系人排序头像交换异常：${e.javaClass.simpleName}: ${e.message}")
            false
        } finally {
            if (!tmpAHoldsA) tmpA.delete()
        }
    }

    /**
     * 同分区原子移动：同目录 [File.renameTo] 底层即 rename(2) 系统调用，
     * 目标已存在时原子替换，API 24+ 全兼容。
     * 不使用 API 26 才引入的 NIO 文件移动接口：在 Android 7.x 上会抛
     * NoSuchMethodError / NoClassDefFoundError，属于 Error，无法被 catch (Exception) 捕获。
     */
    private fun moveAtomic(from: File, to: File): Boolean {
        if (!from.isFile || from.parentFile != to.parentFile) return false
        return from.renameTo(to) && to.isFile
    }

    fun avatarFile(ctx: Context, i: Int): File {
        val dir = File(ctx.filesDir, "avatars")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "contact_$i.jpg")
    }

    /**
     * 头像解码结果的内存缓存（按槽位）。
     * 桌面每次 onResume（从设置页返回、通话结束、亮屏）都要重新贴 3 张头像，
     * 每次都从磁盘解码 512px JPEG 会在主线程上白等几十毫秒，桌面可能掉一帧。
     * 这里缓存解码后的位图，只在上传/删除/交换头像时失效。
     */
    private val avatarCache = arrayOfNulls<Bitmap>(COUNT)

    /** 清除头像缓存（不回收位图，交给 GC，避免界面上还在显示时被 recycle） */
    fun invalidateAvatarCache() {
        avatarCache.fill(null)
    }

    fun loadAvatar(ctx: Context, i: Int): Bitmap? {
        if (i < 0 || i >= COUNT) return null
        avatarCache[i]?.let { return it }
        val f = avatarFile(ctx, i)
        if (!f.exists()) return null
        val bmp = try {
            BitmapFactory.decodeFile(f.absolutePath)
        } catch (_: Exception) {
            null
        }
        if (bmp != null) avatarCache[i] = bmp
        return bmp
    }

    /** 保存头像位图到该联系人固定路径（JPEG 压缩） */
    fun saveAvatar(ctx: Context, i: Int, bmp: Bitmap) {
        avatarFile(ctx, i).outputStream().use {
            bmp.compress(Bitmap.CompressFormat.JPEG, 88, it)
        }
        avatarCache[i] = null
    }

    /**
     * 编辑页的「待提交头像」：选图 / 拍照回调先写到这里，只有点「保存」且联系人记录
     * 写入成功才转正到 [avatarFile]；点返回或删除联系人时直接丢弃，取消编辑绝不生效。
     */
    fun pendingAvatarFile(ctx: Context, i: Int): File =
        File(ctx.cacheDir, "pending_avatar_$i.jpg")

    fun savePendingAvatar(ctx: Context, i: Int, bmp: Bitmap) {
        pendingAvatarFile(ctx, i).outputStream().use {
            bmp.compress(Bitmap.CompressFormat.JPEG, 88, it)
        }
    }

    fun loadPendingAvatar(ctx: Context, i: Int): Bitmap? {
        val f = pendingAvatarFile(ctx, i)
        if (!f.isFile || f.length() <= 0L) return null
        return decodeFile(f.absolutePath)
    }

    /**
     * 转正待提交头像；无待提交头像时返回 true。
     * 先在目标同目录写暂存文件再原子替换，失败时保留 pending 文件以便重试，不影响已有正式头像。
     */
    fun commitPendingAvatar(ctx: Context, i: Int): Boolean {
        val pending = pendingAvatarFile(ctx, i)
        if (!pending.isFile || pending.length() <= 0L) return true
        val target = avatarFile(ctx, i)
        val staging = File(target.parentFile, "${target.name}.commit.tmp")
        return try {
            staging.outputStream().use { out -> pending.inputStream().use { it.copyTo(out) } }
            if (!moveAtomic(staging, target)) return false
            avatarCache[i] = null
            pending.delete()
            true
        } catch (e: Exception) {
            CrashLogger.trace("头像转正失败：${e.javaClass.simpleName}: ${e.message}")
            false
        } finally {
            // pending 在转正成功前始终保留完整副本，staging 不是唯一数据，
            // 因此无论成功、失败或异常，清理 staging 都不会造成头像丢失。
            staging.delete()
        }
    }

    fun discardPendingAvatar(ctx: Context, i: Int) {
        pendingAvatarFile(ctx, i).delete()
    }

    /**
     * 从相册 URI 解码为缩放后的位图：先只读尺寸，再按 inSampleSize 采样解码，
     * 避免把 4000×3000 之类的大图一次性读进内存导致 OOM。
     * 相机拍照路径请改用 [decodeFile]，两者采样口径一致。
     */
    fun decodeUri(ctx: Context, uri: Uri, maxPx: Int = 512): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
            opts.inSampleSize = computeSample(opts.outWidth, opts.outHeight, maxPx)
            opts.inJustDecodeBounds = false
            ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        } catch (_: OutOfMemoryError) {
            // 采样后仍极端超限时兜底返回 null，交给调用方提示「图片读取失败」，而不是崩溃
            null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 从拍照得到的文件路径解码位图，同样用「先读尺寸、再采样」两阶段解码。
     * 修复老实现直接 decodeFile 全尺寸大图（拍照原图常达数千万像素）撑爆内存闪退的问题。
     * 返回的最大边不会超过 maxPx 量级，可直接用于头像。
     */
    fun decodeFile(path: String, maxPx: Int = 512): Bitmap? {
        // 先做文件级兜底：不存在 / 空文件直接返回 null。
        // 与 cameraTaker 回调里的 f.exists() && f.length() > 0 保持同一口径，
        // 也避免某些平台对缺失路径仍返回一个占位 Bitmap 而被误当成有效头像。
        val file = File(path)
        if (!file.isFile || file.length() <= 0L) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = computeSample(bounds.outWidth, bounds.outHeight, maxPx)
            }
            BitmapFactory.decodeFile(path, opts)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun computeSample(w: Int, h: Int, max: Int): Int {
        var s = 1
        while (w / s > max || h / s > max) s *= 2
        return s
    }
}
