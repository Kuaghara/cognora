package org.example.front

import androidx.compose.ui.window.ComposeUIViewController

// iOS 的 UI 入口：返回一个 UIKit 可托管的 ComposeViewController。
fun MainViewController() = ComposeUIViewController { App() }
