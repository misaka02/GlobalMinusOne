package com.example.globalminusone.screenassistant

import android.content.Context
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.ScreenTranslateEngine
import com.example.globalminusone.data.TraditionalTranslateProvider
import com.example.globalminusone.data.storage.AppPrefs
import java.net.URI

/**
 * Transparent network destination disclosure for online screen translation engines, distinguishing
 * default keyless traditional AUTO fallback (Bing/Edge -> Google -> MyMemory) from configured LLM APIs.
 */
internal object ScreenTranslateNetworkDisclosure {
    private const val KEY_ACKED = "online_translate_notice_acked"

    fun describeActiveDestination(config: ScreenAssistantConfig): String =
        when (config.translateEngine) {
            ScreenTranslateEngine.OFFLINE_LEXICON ->
                "离线词库（不向外部发送识别文本）"
            ScreenTranslateEngine.BILIBILI_INDEX ->
                "B站免费 Index-Translate 在线神经翻译（仅在触发翻译时发送识别文本）"
            ScreenTranslateEngine.LLM_API -> {
                val host = runCatchingCancellable { URI(config.llmBaseUrl.trim()).host.orEmpty() }
                    .getOrDefault("").ifBlank { "已配置大模型接口" }
                "自定义大模型接口（$host · 仅在触发翻译时发送识别文本）"
            }
            ScreenTranslateEngine.TRADITIONAL_FREE -> when (config.traditionalProvider) {
                TraditionalTranslateProvider.AUTO ->
                    "在线传统翻译 AUTO（默认优先 Bing/Edge，失败或未译时自动回退 Google / MyMemory）"
                TraditionalTranslateProvider.BING_WEB ->
                    "Bing / Edge 在线翻译（仅发送识别文本）"
                TraditionalTranslateProvider.GOOGLE_WEB ->
                    "Google 网页在线翻译（仅发送识别文本）"
                TraditionalTranslateProvider.MY_MEMORY ->
                    "MyMemory 在线翻译（仅发送识别文本）"
                TraditionalTranslateProvider.CUSTOM_LIBRE ->
                    "自定义 LibreTranslate 接口（仅发送识别文本）"
            }
        }

    fun buildFirstTimeOnlineNotice(config: ScreenAssistantConfig): String? {
        if (config.translateEngine == ScreenTranslateEngine.OFFLINE_LEXICON) return null
        return "首次在线翻译提示：当前将使用 ${describeActiveDestination(config)}；仅发送 OCR 识别出的文字片段，不自动上传整张截图，可在设置中随时切换离线或自定义接口。"
    }

    fun requiresFirstTimeConsent(config: ScreenAssistantConfig, alreadyAcknowledged: Boolean): Boolean =
        !alreadyAcknowledged && buildFirstTimeOnlineNotice(config) != null

    fun hasAcknowledgedOnlineNotice(context: Context): Boolean =
        AppPrefs.open(context, AppPrefs.TRANSLATE_DISCLOSURE)
            .getBoolean(KEY_ACKED, false)

    fun markOnlineNoticeAcknowledged(context: Context) {
        AppPrefs.open(context, AppPrefs.TRANSLATE_DISCLOSURE)
            .edit().putBoolean(KEY_ACKED, true).apply()
    }
}
