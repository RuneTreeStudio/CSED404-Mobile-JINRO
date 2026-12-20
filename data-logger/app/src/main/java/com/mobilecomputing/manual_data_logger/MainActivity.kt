package com.mobilecomputing.manual_data_logger

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.mobilecomputing.manual_data_logger.data.cloud.CloudSyncWorker
import com.mobilecomputing.manual_data_logger.data.cloud.CycleDownload
import com.mobilecomputing.manual_data_logger.ui.LanguagePrefs
import com.mobilecomputing.manual_data_logger.ui.MainContainerScreen
import com.mobilecomputing.manual_data_logger.ui.theme.ManualDataLoggerTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        // Android may not have run the daily job yet.
        lifecycleScope.launch { CycleDownload.get(applicationContext).downloadIfStale() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LanguagePrefs.load(applicationContext) // before the first frame, so it is drawn in the chosen language
        enableEdgeToEdge()
        CloudSyncWorker.schedule(applicationContext) // sync the local logs to the database daily
        setContent {
            ManualDataLoggerTheme { 
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    MainContainerScreen()
                }
            }
        }
    }
}
