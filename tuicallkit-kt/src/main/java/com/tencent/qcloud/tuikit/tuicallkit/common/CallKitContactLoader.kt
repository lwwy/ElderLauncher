package com.tencent.qcloud.tuikit.tuicallkit.common

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import com.bumptech.glide.Glide
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import io.trtc.tuikit.atomicxcore.api.contact.ContactInfo
import io.trtc.tuikit.atomicxcore.api.contact.ContactStore
import io.trtc.tuikit.atomicxcore.api.contact.GetContactInfoCompletionHandler

object CallKitContactLoader {

    private val logger = CallKitLogger.getLogger("CallKitContactLoader")

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * 本地姓名提供者：由宿主 App 注入（按 userId 返回联系人姓名）。
     * 腾讯云 ContactStore 未配置用户资料时查不到昵称，来电会一直显示 userId（视频账号）。
     * 注入后，来电优先显示本地联系人姓名。返回 null 表示无本地映射，继续用云端昵称/userId。
     */
    @Volatile
    private var nameProvider: ((String) -> String?)? = null

    fun setNameProvider(provider: (String) -> String?) {
        nameProvider = provider
    }

    fun load(userIDs: List<String>, onProfile: (String, String?, String?, Bitmap?) -> Unit) {
        if (userIDs.isEmpty()) {
            return
        }
        // 先取本地姓名映射（同步、无网络），通话界面会立即用它替换 userId
        val localNames = userIDs.associate { id -> id to nameProvider?.invoke(id) }
        ContactStore.shared.getContactInfo(userIDs, object : GetContactInfoCompletionHandler {
            override fun onSuccess(contactInfoList: List<ContactInfo>) {
                for (info in contactInfoList) {
                    // 本地姓名优先；没有本地映射才用云端昵称
                    val nickname = localNames[info.userID]?.takeIf { it.isNullOrEmpty().not() }
                        ?: info.nickname
                    val avatarURL = info.avatarURL
                    loadAvatar(avatarURL) { bitmap -> onProfile(info.userID, nickname, avatarURL, bitmap) }
                }
                // 云端没返回资料的用户：若本地有姓名，也要回调一次让界面显示姓名
                for (id in userIDs) {
                    if (contactInfoList.none { it.userID == id }) {
                        val local = localNames[id]
                        if (!local.isNullOrEmpty()) {
                            mainHandler.post { onProfile(id, local, null, null) }
                        }
                    }
                }
            }

            override fun onFailure(code: Int, desc: String) {
                logger.warn("getContactInfo failed: code=$code desc=$desc")
                // 查询失败时也要用本地姓名兜底，避免来电一直显示 userId
                for (id in userIDs) {
                    val local = localNames[id]
                    if (!local.isNullOrEmpty()) {
                        mainHandler.post { onProfile(id, local, null, null) }
                    }
                }
            }
        })
    }

    fun loadAvatarPaths(userIDs: List<String>, onDone: (Map<String, String>) -> Unit) {
        if (userIDs.isEmpty()) {
            mainHandler.post { onDone(emptyMap()) }
            return
        }
        ContactStore.shared.getContactInfo(userIDs, object : GetContactInfoCompletionHandler {
            override fun onSuccess(contactInfoList: List<ContactInfo>) {
                val results = mutableMapOf<String, String>()
                if (contactInfoList.isEmpty()) {
                    mainHandler.post { onDone(results) }
                    return
                }
                var pending = contactInfoList.size
                val lock = Any()
                for (info in contactInfoList) {
                    loadAvatarFile(info.avatarURL) { path ->
                        synchronized(lock) {
                            if (!path.isNullOrEmpty()) {
                                results[info.userID] = path
                            }
                            pending -= 1
                            if (pending == 0) {
                                mainHandler.post { onDone(results.toMap()) }
                            }
                        }
                    }
                }
            }

            override fun onFailure(code: Int, desc: String) {
                logger.warn("getContactInfo failed: code=$code desc=$desc")
                mainHandler.post { onDone(emptyMap()) }
            }
        })
    }

    fun loadAvatarBitmap(url: String, callback: (Bitmap?) -> Unit) {
        loadAvatar(url, callback)
    }

    private fun loadAvatarFile(url: String?, callback: (String?) -> Unit) {
        if (url.isNullOrEmpty()) {
            mainHandler.post { callback(null) }
            return
        }
        Thread {
            val file = try {
                Glide.with(CallKitContext.requireContext()).asFile().load(url).submit().get()
            } catch (e: Exception) {
                logger.warn("avatar file download failed: ${e.javaClass.simpleName}")
                null
            }
            mainHandler.post { callback(file?.absolutePath) }
        }.start()
    }

    private fun loadAvatar(url: String?, callback: (Bitmap?) -> Unit) {
        if (url.isNullOrEmpty()) {
            mainHandler.post { callback(null) }
            return
        }
        Glide.with(CallKitContext.requireContext())
            .asBitmap()
            .load(url)
            .into(object : CustomTarget<Bitmap>() {
                override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                    callback(resource)
                }

                override fun onLoadFailed(errorDrawable: Drawable?) {
                    logger.warn("avatar load failed")
                    callback(null)
                }

                override fun onLoadCleared(placeholder: Drawable?) {}
            })
    }
}
