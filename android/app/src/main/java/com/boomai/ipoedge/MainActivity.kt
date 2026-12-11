package com.boomai.ipoedge

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import com.boomai.ipoedge.ui.LocalAppContainer
import com.boomai.ipoedge.ui.nav.AppNav
import com.boomai.ipoedge.ui.theme.IpoEdgeTheme

class MainActivity : ComponentActivity() {

    private var pendingIpoId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingIpoId = intent?.getStringExtra(EXTRA_IPO_ID)
        val container = (application as IpoEdgeApp).container

        setContent {
            IpoEdgeTheme {
                CompositionLocalProvider(LocalAppContainer provides container) {
                    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
                    LaunchedEffect(Unit) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) {
                            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                    AppNav(openIpoId = pendingIpoId, onOpenIpoHandled = { pendingIpoId = null })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingIpoId = intent.getStringExtra(EXTRA_IPO_ID)
    }

    companion object {
        const val EXTRA_IPO_ID = "ipoId"
    }
}
