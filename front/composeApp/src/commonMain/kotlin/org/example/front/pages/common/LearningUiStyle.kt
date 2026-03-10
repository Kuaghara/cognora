package org.example.front.pages.common

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

object LearningUiStyle {
    val pageHorizontalPadding = 4.dp
    val pageSectionSpacing = 10.dp
    val sectionSpacing = 8.dp
    val cardInnerPadding = 12.dp
    val cardInnerPaddingLarge = 14.dp
    val pageBottomSafePadding = 108.dp

    val topCardCorner = 18.dp
    val primaryCardCorner = 18.dp
    val secondaryCardCorner = 14.dp
    val chipCorner = 999.dp
    val buttonCorner = 12.dp
    val buttonHeight = 38.dp

    val lowElevation = 1.dp

    const val noticeAlpha = 0.50f
    const val subtleAlpha = 0.45f
    const val hintAlpha = 0.18f

    val contentPadding = PaddingValues(
        start = pageHorizontalPadding,
        end = pageHorizontalPadding,
        bottom = pageBottomSafePadding
    )
}

@Composable
fun learningTopCardColors(): CardColors = CardDefaults.cardColors(
    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)
)

@Composable
fun learningPrimaryCardColors(): CardColors = CardDefaults.cardColors(
    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.76f)
)

@Composable
fun learningSecondaryCardColors(): CardColors = CardDefaults.cardColors(
    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.52f)
)

@Composable
fun learningNoticeCardColors(): CardColors = CardDefaults.cardColors(
    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f)
)
