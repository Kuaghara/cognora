@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package org.example.front.pages.wrongbook

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.backhandler.BackHandler
import kotlinx.coroutines.delay
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

private const val WRONG_BOOK_NOTICE_AUTO_DISMISS_MS = 3_000L

@Composable
fun WrongBookRoute(
    userId: Long,
    onBack: () -> Unit,
    onOpenPhoto: () -> Unit = {},
    initialTab: WrongBookTab = WrongBookTab.Records,
    externalRefreshToken: Long = 0L
) {
    val wrongBookViewModel: WrongBookViewModel = koinViewModel(
        key = "wrong-book-$userId"
    ) {
        parametersOf(userId)
    }
    val uiState by wrongBookViewModel.state.collectAsState()
    var notice by remember { mutableStateOf<String?>(null) }

    val latestOnBack by rememberUpdatedState(onBack)
    val latestOnOpenPhoto by rememberUpdatedState(onOpenPhoto)
    BackHandler {
        wrongBookViewModel.dispatch(resolveWrongBookSystemBackIntent(uiState))
    }

    LaunchedEffect(wrongBookViewModel) {
        wrongBookViewModel.effects.collect { effect ->
            when (effect) {
                WrongBookUiEffect.NavigateBack -> latestOnBack()
                WrongBookUiEffect.OpenPhoto -> latestOnOpenPhoto()
                is WrongBookUiEffect.ShowMessage -> notice = effect.message
            }
        }
    }

    LaunchedEffect(notice) {
        if (!notice.isNullOrBlank()) {
            delay(WRONG_BOOK_NOTICE_AUTO_DISMISS_MS)
            notice = null
        }
    }

    LaunchedEffect(userId, initialTab, externalRefreshToken) {
        wrongBookViewModel.dispatch(
            WrongBookUiIntent.Load(
                userId = userId,
                initialTab = initialTab,
                externalRefreshToken = externalRefreshToken
            )
        )
    }

    DisposableEffect(wrongBookViewModel) {
        onDispose {
            wrongBookViewModel.dispatch(WrongBookUiIntent.Dispose)
        }
    }

    WrongBookPage(
        uiState = uiState,
        actionNotice = notice,
        onIntent = wrongBookViewModel::dispatch
    )
}
