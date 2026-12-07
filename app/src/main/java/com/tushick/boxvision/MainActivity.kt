package com.tushick.boxvision

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.tushick.boxvision.app.BoxVisionAppRoot
import com.tushick.boxvision.core.security.configureAppCheck
import com.tushick.boxvision.diagnostics.CrashLogger

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    CrashLogger.init(applicationContext)
    configureAppCheck(this, intent)
    enableEdgeToEdge()
    setContent {
      BoxVisionAppRoot()
    }
  }
}
