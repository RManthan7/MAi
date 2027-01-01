package com.mai.assistant

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import com.mai.assistant.ui.MAiScaffold
import com.mai.assistant.ui.theme.MaiTheme
import com.mai.assistant.viewmodel.MaiViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: MaiViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { /* Permissions are checked dynamically when invoked */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Request mic permission politely once for voice push-to-talk; camera torch uses CameraManager
        permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        setContent {
            MaiTheme {
                MAiScaffold(vm = viewModel)
            }
        }
    }
}
