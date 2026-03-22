package org.example.front.pages.common

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

object LearningUiStyle {
    val pageHorizontalPadding = 8.dp
    val pageSectionSpacing = 12.dp
    val sectionSpacing = 8.dp
    val cardInnerPadding = 14.dp
    val cardInnerPaddingLarge = 16.dp
    val pageBottomSafePadding = 108.dp

    val topCardCorner = 20.dp
    val primaryCardCorner = 20.dp
    val secondaryCardCorner = 16.dp
    val chipCorner = 999.dp
    val buttonCorner = 12.dp
    val buttonHeight = 40.dp

    val lowElevation = 2.dp

    const val noticeAlpha = 0.64f
    const val subtleAlpha = 0.52f
    const val hintAlpha = 0.20f

    val contentPadding = PaddingValues(
        start = pageHorizontalPadding,
        end = pageHorizontalPadding,
        bottom = pageBottomSafePadding
    )
}

@Composable
fun learningTopCardColors(): CardColors = CardDefaults.cardColors(
    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f)
)

@Composable
fun learningPrimaryCardColors(): CardColors = CardDefaults.cardColors(
    containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.94f)
)

@Composable
fun learningSecondaryCardColors(): CardColors = CardDefaults.cardColors(
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.90f)
)

@Composable
fun learningNoticeCardColors(): CardColors = CardDefaults.cardColors(
    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.88f)
)
