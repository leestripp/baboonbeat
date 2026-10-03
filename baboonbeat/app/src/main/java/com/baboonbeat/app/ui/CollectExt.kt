package com.baboonbeat.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow

@Composable
fun <T> StateFlow<T>.collectWithLifecycle(): State<T> {
    val lifecycleOwner = LocalLifecycleOwner.current
    return collectAsStateWithLifecycle(lifecycleOwner = lifecycleOwner)
}
