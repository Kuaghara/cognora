package org.example.front

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import org.example.front.platform.ActivityHolder
import org.example.front.platform.PhotoInputBridge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // 让内容延伸到系统栏区域，配合声明式界面做沉浸式布局。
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
            // 关闭系统强制导航栏对比度，避免深色场景下底部出现额外遮罩。
            window.isNavigationBarContrastEnforced = false
        }
        ActivityHolder.currentActivity = this
        PhotoInputBridge.install(this)

        // 应用入口：挂载根界面。
        setContent {
            App()
        }
    }

    override fun onResume() {
        super.onResume()
        // 部分 OEM 相机会写盘成功但不派发 Activity Result；恢复前台时检查落盘结果。
        PhotoInputBridge.onHostResumed()
    }

    override fun onDestroy() {
        PhotoInputBridge.detach(this)
        if (ActivityHolder.currentActivity === this) {
            ActivityHolder.currentActivity = null
        }
        super.onDestroy()
    }
}

@Preview
@Composable
fun AppAndroidPreview() {
    // 预览入口：便于在开发工具中查看界面结构。
    App()
}
