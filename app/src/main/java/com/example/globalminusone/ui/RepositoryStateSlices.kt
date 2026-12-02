package com.example.globalminusone.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.state.selectSlice

@Composable
internal fun <T> MinusOneRepository.collectStateSlice(
    key: Any? = Unit,
    selector: (GlobalMinusOneState) -> T
): State<T> = key(this, key) {
    val latestSelector by rememberUpdatedState(selector)
    val flow = remember(this, key) { state.selectSlice { latestSelector(it) } }
    val initial = remember(this, key) { latestSelector(state.value) }
    flow.collectAsState(initial = initial)
}
