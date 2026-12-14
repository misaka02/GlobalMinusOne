package com.example.globalminusone

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.example.globalminusone.data.backup.GoogleDriveAuthStore
import com.example.globalminusone.data.backup.isGoogleOAuthRedirectUri
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory

/**
 * Receives the system browser OAuth 2.0 PKCE redirect (`com.example.globalminusone:/oauth2redirect`),
 * validates CSRF `state` inside [GoogleDriveAuthStore.deliverCallbackUri] (including encrypted-disk
 * recovery after process death), and routes back to [MainActivity] on the Backup/Config screen.
 */
class OAuthRedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        val isOAuthRoute = isGoogleOAuthRedirectUri(uri)
        val handled = GoogleDriveAuthStore.deliverCallbackUri(uri, context = this)
        if (handled) {
            AppRuntimeLogStore.info(
                RuntimeLogCategory.WEBDAV,
                "GDRIVE_OAUTH_CALLBACK",
                "收到 Google OAuth 回调，正在返回配置页完成令牌交换"
            )
        } else if (isOAuthRoute) {
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.WEBDAV,
                "GDRIVE_OAUTH_CALLBACK_FAIL",
                "收到 Google OAuth 回调，但授权会话缺失或 state 校验失败"
            )
        }
        if (handled || isOAuthRoute) {
            val resumeIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("open_screen", "CONFIG")
            }
            startActivity(resumeIntent)
        }
        finish()
    }
}
