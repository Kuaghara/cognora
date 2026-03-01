package org.example.front

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import org.example.front.pages.root.AppRootRoute
import org.example.front.ui.theme.EduTheme

@Preview
@Composable
fun App() {
    EduTheme {
        AppRootRoute()
    }
}
