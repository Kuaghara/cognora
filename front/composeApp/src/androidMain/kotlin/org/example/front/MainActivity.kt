package org.example.front

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import org.example.front.platform.ActivityHolder

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // 让内容绘制到系统栏区域，配合 Compose 做沉浸式布局。
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                lightScrim = android.graphics.Color.TRANSPARENT,
                darkScrim = android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.auto(
                lightScrim = android.graphics.Color.TRANSPARENT,
                darkScrim = android.graphics.Color.TRANSPARENT
            )
        )
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            // 禁用系统强制导航栏对比度，避免深色模式下底部被加一层浅色遮罩。
            window.isNavigationBarContrastEnforced = false
        }
        ActivityHolder.currentActivity = this

        // Android 应用入口：把根 Composable 挂载到 Activity。
        setContent {
            App()
        }
    }

    override fun onDestroy() {
        if (ActivityHolder.currentActivity === this) {
            ActivityHolder.currentActivity = null
        }
        super.onDestroy()
    }
}

@Preview
@Composable
fun AppAndroidPreview() {
    // IDE 预览入口，便于不跑真机也能看 UI 结构。
    App()
}
