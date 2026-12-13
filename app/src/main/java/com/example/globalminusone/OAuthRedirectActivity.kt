package com.example.globalminusone

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.example.globalminusone.data.backup.GoogleDriveAuthStore

/**
 * Receives the system browser OAuth 2.0 PKCE redirect (`com.example.globalminusone://oauth2redirect`),
 * validates CSRF `state` inside [GoogleDriveAuthStore.deliverCallbackUri], and returns focus to [MainActivity].
 */
class OAuthRedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val handled = GoogleDriveAuthStore.deliverCallbackUri(intent?.data)
        if (handled) {
            val resumeIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(resumeIntent)
        }
        finish()
    }
}
