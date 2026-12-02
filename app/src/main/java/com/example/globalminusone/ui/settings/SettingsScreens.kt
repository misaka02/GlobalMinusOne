package com.example.globalminusone.ui.settings

import androidx.compose.runtime.Composable
import com.example.globalminusone.data.MinusOneRepository

@Composable
fun GlobalMinusOneMainApp(
    repository: MinusOneRepository,
    initialScreen: String? = null,
    navigationRequest: SettingsNavigationRequest? = null,
    onConsumeNavigationRequest: (Long) -> Unit = {},
    onReturnToPanel: () -> Unit = {}
) {
    MainWorkspaceShell(
        repository = repository,
        initialScreen = initialScreen,
        navigationRequest = navigationRequest,
        onConsumeNavigationRequest = onConsumeNavigationRequest,
        onReturnToPanel = onReturnToPanel
    )
}

data class AppItemInfo(val packageName: String, val label: String)
