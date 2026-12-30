package com.example.globalminusone.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.state.selectDistinctSlice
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

/**
 * Collects a state slice using a custom equivalence check and [referentialEqualityPolicy] on the
 * Compose state box so tree-bearing slices never repeat deep structural `equals` in Compose.
 */
@Composable
internal fun <T> MinusOneRepository.collectDistinctStateSlice(
    key: Any? = Unit,
    areEquivalent: (old: T, new: T) -> Boolean,
    selector: (GlobalMinusOneState) -> T
): State<T> = key(this, key) {
    val latestSelector by rememberUpdatedState(selector)
    val latestEquivalent by rememberUpdatedState(areEquivalent)
    val flow = remember(this, key) {
        state.selectDistinctSlice(
            areEquivalent = { old, new -> latestEquivalent(old, new) },
            selector = { latestSelector(it) }
        )
    }
    val observed = remember(this, key) {
        mutableStateOf(latestSelector(state.value), referentialEqualityPolicy())
    }
    LaunchedEffect(this, key, flow) {
        flow.collect { next ->
            if (!latestEquivalent(observed.value, next)) {
                observed.value = next
            }
        }
    }
    observed
}
