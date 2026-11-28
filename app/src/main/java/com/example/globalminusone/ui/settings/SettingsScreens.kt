package com.example.globalminusone.ui.settings

import androidx.compose.runtime.Composable
import com.example.globalminusone.data.MinusOneRepository

@Composable
fun GlobalMinusOneMainApp(
    repository: MinusOneRepository,
    initialScreen: String? = null,
    navigationRequest: SettingsNavigationRequest? = null,
    onReturnToPanel: () -> Unit = {}
) {
    MainWorkspaceShell(
        repository = repository,
        initialScreen = initialScreen,
        navigationRequest = navigationRequest,
        onReturnToPanel = onReturnToPanel
    )
}

data class AppItemInfo(val packageName: String, val label: String)
