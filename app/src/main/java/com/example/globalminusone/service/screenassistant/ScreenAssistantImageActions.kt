package com.example.globalminusone.service.screenassistant

import com.example.globalminusone.screenassistant.ScreenAssistantWorkSession
import kotlinx.coroutines.Job

/** One action path shared by the floating capsule, gallery, and screenshot menu. */
internal class ScreenAssistantImageActions<Image, Share>(
    private val session: ScreenAssistantWorkSession,
    private val port: Port<Image, Share>
) {
    enum class Action { COPY, SAVE, SHARE }

    interface Port<Image, Share> {
        suspend fun copy(image: Image)
        suspend fun save(image: Image): Boolean
        suspend fun stash(image: Image): Boolean = false
        suspend fun prepareShare(image: Image): Share?
        fun discardPreparedShare(prepared: Share) {}
        fun share(image: Image, prepared: Share)
        fun feedback(message: String)
    }

    fun dispatch(action: Action, image: Image, copyFeedback: String = "已复制图片"): Job? {
        if (!session.isActive) return null
        val label = when (action) {
            Action.COPY -> "复制图片"
            Action.SAVE -> "保存提图"
            Action.SHARE -> "分享提图"
        }
        return session.launch(label) { executeAction(action, image, copyFeedback) }
    }

    fun dispatchStash(image: Image): Job? {
        if (!session.isActive) return null
        return session.launch("暂存中转站") {
            val stashed = port.stash(image)
            reportIfActive(if (stashed) "已暂存图片至中转站" else "暂存图片失败")
        }
    }

    private suspend fun executeAction(action: Action, image: Image, copyFeedback: String) {
        when (action) {
            Action.COPY -> {
                port.copy(image)
                reportIfActive(copyFeedback)
            }
            Action.SAVE -> {
                val saved = port.save(image)
                reportIfActive(if (saved) "已保存至相册" else "保存失败")
            }
            Action.SHARE -> {
                val prepared = port.prepareShare(image) ?: return
                if (session.isActive) port.share(image, prepared) else port.discardPreparedShare(prepared)
            }
        }
    }

    private fun reportIfActive(message: String) {
        if (session.isActive) port.feedback(message)
    }
}
