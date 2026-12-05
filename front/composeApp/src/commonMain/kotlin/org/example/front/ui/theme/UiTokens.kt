package org.example.front.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.time.Duration.Companion.milliseconds

/**
 * v10 design tokens (WCAG AA calibrated).
 *
 * This file is the only Compose source allowed to declare color literals.
 * Values mirror docs/design/v10-tokens.css and docs/06-ui-design-standard.md.
 */
object UiTokens {

    object Colors {
        val primary = Color(0xFF146655)
        val primaryStrong = Color(0xFF0E4D40)
        val primarySoft = Color(0xFFE3F1EC)
        val onPrimary = Color(0xFFFFFFFF)
        val accent = Color(0xFFD7EF9A)

        val background = Color(0xFFFFFFFF)
        val canvas = Color(0xFFF3F5F4)
        val surface = Color(0xFFF7F9F8)
        val surfaceMuted = Color(0xFFEBEEED)
        val surfaceCard = background
        val surfaceTint = surface
        val surface2 = surfaceMuted

        val text = Color(0xFF15211D)
        val textSecondary = Color(0xFF3E4D47)
        val muted = textSecondary
        val hint = Color(0xFF55645E)
        val ink = text
        val ink2 = textSecondary
        val inkLabel = textSecondary

        val border = Color(0xFFDCE4E0)
        val borderStrong = Color(0xFF7F938B)
        val borderCard = border
        val borderInput = Color(0xFFCFDAD5)
        val line = border

        val success = Color(0xFF216642)
        val successSoft = Color(0xFFE3F2EA)
        val warning = Color(0xFF7D4F0F)
        val warningSoft = Color(0xFFFAF0D7)
        val error = Color(0xFFA93838)
        val errorSoft = Color(0xFFFCE8E6)
        val info = Color(0xFF2D5C78)
        val infoSoft = Color(0xFFE5F0F6)

        val darkSurface = Color(0xFF1A332B)
        val darkText = Color(0xFFF6FAF8)
        val darkMuted = Color(0xFFC6D8D0)
        val onDark = Color(0xFFFFFFFF)
        val onDarkSoft = Color(0xFFD9E5DF)
        val onDarkBorder = Color(0xFF4A695E)
        val onDarkProgress = Color(0xFF36544A)
        val white = onDark

        val camera = Color(0xFF152620)
        val cameraText = Color(0xFFDCECE4)
        val cameraFrame = Color(0xFFE7F4EF)
        val device = Color(0xFF1B2C26)
        val selection = Color(0xFFFEF0C7)
        val readerText = Color(0xFF22302B)

        val math = Color(0xFF2E5E7A)
        val mathSoft = Color(0xFFE6F0F5)
        val language = Color(0xFF7E4868)
        val languageSoft = Color(0xFFF5EBF1)
        val memorize = Color(0xFF7A5214)
        val memorizeSoft = Color(0xFFF8EEDC)
        val review = Color(0xFF94412A)
        val reviewSoft = Color(0xFFF9EAE4)
        val reading = Color(0xFF455692)
        val readingSoft = Color(0xFFECEFFA)
        val ai = primary
        val aiSoft = primarySoft
        val report = math
        val reportSoft = mathSoft

        val authSurface = Color(0xFFF7F9F8)
        val authBorder = Color(0xFFCFDAD5)
        val authGradientEnd = authSurface

        val cameraScrim = Color(0x730B1512)
        val toggleShadow = Color(0x22000000)
        val onDarkAccentSubtle = primarySoft
        val onDarkTrack = darkMuted
        val warningBorder = Color(0xFFDFC996)
        val onDarkSubtle = onDarkBorder
        val onDarkTrackStrong = onDarkProgress
        val focusRing = Color(0x55146655)
        val photoBorder = borderStrong
        val legacyDarkSoft = Color(0xFFD7E9E2)
        val legacyBorder = border
        val legacyLine = border
        val legacyCanvas = canvas
        val legacySurface = surface
        val legacyAuth = authSurface
        val primaryDark = primaryStrong
        val lime = accent

        val shadowCard = Color(0x0F12211B)
        val shadowHover = Color(0x1A12211B)
        val shadowFocus = Color(0x33146655)
        val shadowThumb = Color(0x2612211B)
        val shadowScrim = Color(0x6612211B)
        val shadowLegacy = Color(0x1412211B)
        val shadowOnDark = Color(0x12FFFFFF)
        val shadowOnDarkSoft = Color(0x1AFFFFFF)
        val shadowOnDarkProgress = Color(0x24FFFFFF)
        val shadowAmbient = Color(0x28163126)
        val legacyCard = shadowCard
        val legacyFloating = shadowHover
    }

    object Spacing {
        val space0 = 0.dp
        val space2 = 2.dp
        val space4 = 4.dp
        val space6 = 6.dp
        val space8 = 8.dp
        val space10 = 10.dp
        val space12 = 12.dp
        val space14 = 14.dp
        val space16 = 16.dp
        val space18 = 18.dp
        val space20 = 20.dp
        val space22 = 22.dp
        val space24 = 24.dp
        val space26 = 26.dp
        val space28 = 28.dp
        val space30 = 30.dp
        val space32 = 32.dp
        val space36 = 36.dp
        val space40 = 40.dp
        val space48 = 48.dp
        val space54 = 54.dp
        val space64 = 64.dp

        val pageHorizontal = space16
        val appBarHorizontal = space10
        val cardHorizontal = space16
        val cardVertical = space18
        val sectionGap = space24
        val footerTop = space12
        val footerBottom = space14
    }

    object Radius {
        val radius4 = 4.dp
        val radius8 = 8.dp
        val radius9 = 9.dp
        val radius10 = 10.dp
        val radius11 = 11.dp
        val radius12 = 12.dp
        val radius13 = 13.dp
        val radius14 = 14.dp
        val radius16 = 16.dp
        val radius18 = 18.dp
        val radius19 = 19.dp
        val radius20 = 20.dp
        val radius22 = 22.dp
        val radius24 = 24.dp
        val radius28 = 28.dp
        val radius42 = 42.dp
        val pill = 999.dp

        val control = radius14
        val input = radius14
        val card = radius18
        val form = radius22
        val sheet = radius24
    }

    object Typography {
        val font10 = 10.sp
        val font11 = 11.sp
        val font12 = 12.sp
        val font13 = 13.sp
        val font14 = 14.sp
        val font15 = 15.sp
        val font16 = 16.sp
        val font17 = 17.sp
        val font18 = 18.sp
        val font20 = 20.sp
        val font23 = 23.sp
        val font28 = 28.sp
        val font30 = 30.sp
        val font31 = 31.sp
        val font32 = 32.sp
        val font34 = 34.sp

        val line14 = 14.sp
        val line16 = 16.sp
        val line17 = 17.sp
        val line18 = 18.sp
        val line19 = 19.sp
        val line20 = 20.sp
        val line21 = 21.sp
        val line22 = 22.sp
        val line23 = 23.sp
        val line24 = 24.sp
        val line25 = 25.sp
        val line26 = 26.sp
        val line27 = 27.sp
        val line28 = 28.sp
        val line29 = 29.sp
        val line30 = 30.sp
        val line34 = 34.sp
        val line38 = 38.sp
        val line40 = 40.sp
        val line42 = 42.sp

        val uiSans = FontFamily.SansSerif
        val readingSerif = FontFamily.Serif
        const val tabularNums = "tnum"
    }

    object Motion {
        val fastDuration = 150.milliseconds
        val baseDuration = 220.milliseconds
        val standardEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    }

    object Elevation {
        val none = 0.dp
        val card = 1.dp
        val floating = 8.dp
        val drawer = 12.dp
        val modal = 20.dp
    }

    object Sizes {
        val hairline = 1.dp
        val pillMinHeight = 26.dp
        val iconButton = 44.dp
        val segmentedItemMinHeight = 44.dp
        val selectionActionMinHeight = 44.dp
        val touchTarget = 48.dp
        val inputHeight = 50.dp
        val tabItemHeight = 56.dp
        val appBarHeight = 58.dp
        val listItemMinHeight = 68.dp
        val tabBarHeight = 66.dp
        val emptyIcon = 48.dp
        val chipHeight = 40.dp
        val readerMaxMeasure = 600.dp
    }

    object Alpha {
        val disabled = 0.48f
        val pressed = 0.88f
    }

    object ZIndex {
        val scrim = 50
        val drawer = 60
        val modal = 70
        val toast = 90
    }
}

fun TextStyle.tabularNums(): TextStyle = copy(fontFeatureSettings = UiTokens.Typography.tabularNums)
