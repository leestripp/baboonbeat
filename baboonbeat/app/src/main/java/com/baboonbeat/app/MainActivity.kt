package com.baboonbeat.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.baboonbeat.app.ui.AppRoot
import com.baboonbeat.app.ui.BaboonTheme
import com.baboonbeat.app.ui.LibraryViewModel

class MainActivity : ComponentActivity() {

    private val vm: LibraryViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent {
            BaboonTheme {
                AppRoot(vm)
            }
        }
        vm.seedAndRefresh()
    }
}
