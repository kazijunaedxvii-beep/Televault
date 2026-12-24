package com.example.audio

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.VaultGlassColors
import kotlin.math.abs

/**
 * Exact soft neumorphic palette and tokens matching the TeleVault Music Player mockups.
 * Scoped strictly to the Music Player so the rest of the app keeps its global theme unchanged.
 */
object MusicPlayerPalette {
    // Light theme tokens
    val LightBackground = Color(0xFFE6E9EF)
    val LightSurface = Color(0xFFE6E9EF)
    val LightText = Color(0xFF2B303B)
    val LightSecondary = Color(0xFF545B69)
    val LightAccent = Color(0xFF2F5FC4)
    val LightShadowDark = Color(0xFFC3C8D2)
    val LightShadowLight = Color(0xFFFFFFFF)

    // Graphite dark theme tokens (no white glow)
    val DarkBackground = Color(0xFF242629)
    val DarkSurface = Color(0xFF242629)
    val DarkText = Color(0xFFECEEF2)
    val DarkSecondary = Color(0xFFA6ACB7)
    val DarkAccent = Color(0xFF8AB4F8)
    val DarkShadowDark = Color(0xFF17181A)
    val DarkShadowLight = Color(0xFF2E3135)

    // Quick-action icon accents matching the mockup pages
    val HistoryTintLight = Color(0xFF2F5FC4)
    val HistoryTintDark = Color(0xFF8AB4F8)
    val FavoritesTintLight = Color(0xFFD63864)
    val FavoritesTintDark = Color(0xFFF06292)
    val MostPlayedTintLight = Color(0xFF228B4E)
    val MostPlayedTintDark = Color(0xFF52C47E)
    val ShuffleTintLight = Color(0xFFD4890A)
    val ShuffleTintDark = Color(0xFFF4B43E)

    // Soft neumorphic shadow depths
    val RaisedOffset: Dp = 4.dp
    val RaisedBlur: Dp = 9.dp
    val PressedOffset: Dp = 3.dp
    val PressedBlur: Dp = 7.dp
    val SmallRaisedOffset: Dp = 3.dp
    val SmallRaisedBlur: Dp = 6.dp
    val CardRadius: Dp = 18.dp
    val CoverRadius: Dp = 18.dp
    val RowCoverRadius: Dp = 12.dp
    val MiniCoverRadius: Dp = 10.dp
    val PillRadius: Dp = 999.dp

    // Rich tonal cover art fallback gradients matching the 12 mockup pages
    val CoverGradients: List<Pair<Color, Color>> = listOf(
        Color(0xFF822436) to Color(0xFF47121E), // Deep crimson
        Color(0xFF2B6E73) to Color(0xFF143A3D), // Deep teal
        Color(0xFFB57210) to Color(0xFF5F3A05), // Warm amber/ochre
        Color(0xFF4B51A3) to Color(0xFF25285A), // Deep indigo
        Color(0xFF2B6A3F) to Color(0xFF163A22), // Forest green
        Color(0xFF7D3068) to Color(0xFF431838)  // Plum berry
    )

    fun gradientForKey(key: String): Pair<Color, Color> {
        val idx = abs(key.hashCode()) % CoverGradients.size
        return CoverGradients[idx]
    }

    val LightVaultColors = VaultGlassColors(
        isDark = false,
        background = LightBackground,
        surface = LightSurface,
        text = LightText,
        mutedText = LightSecondary,
        accent = LightAccent,
        onAccent = Color(0xFFFFFFFF),
        shadowDark = LightShadowDark,
        shadowLight = LightShadowLight,
        videosColor = Color(0xFF4B51A3),
        docsColor = Color(0xFF228B4E),
        othersColor = Color(0xFFD1D6DF),
        photosColor = Color(0xFF2F5FC4),
        viewerBlack = Color(0xFF111317),
        viewerContentLight = Color(0xFFF1F4F8),
        surfaceMuted = Color(0xFFDDE1E9),
        glassFill = LightSurface,
        glassFillStrong = LightSurface,
        glassFillFallback = LightSurface,
        glassBorder = Color.Transparent,
        glassTopHighlight = Color.Transparent,
        tileBorder = Color.Transparent,
        scrim60 = Color(0x99C3C8D2),
        errorTint = Color(0xFFD63864),
        errorContainer = Color(0xFFF3DFE6)
    )

    val DarkVaultColors = VaultGlassColors(
        isDark = true,
        background = DarkBackground,
        surface = DarkSurface,
        text = DarkText,
        mutedText = DarkSecondary,
        accent = DarkAccent,
        onAccent = Color(0xFF17181A),
        shadowDark = DarkShadowDark,
        shadowLight = DarkShadowLight,
        videosColor = Color(0xFF9EA8FF),
        docsColor = Color(0xFF52C47E),
        othersColor = Color(0xFF1A1C1F),
        photosColor = Color(0xFF8AB4F8),
        viewerBlack = Color(0xFF0E0F11),
        viewerContentLight = Color(0xFFECEEF2),
        surfaceMuted = Color(0xFF2C2F34),
        glassFill = DarkSurface,
        glassFillStrong = DarkSurface,
        glassFillFallback = DarkSurface,
        glassBorder = Color.Transparent,
        glassTopHighlight = Color.Transparent,
        tileBorder = Color.Transparent,
        scrim60 = Color(0xCC17181A),
        errorTint = Color(0xFFF06292),
        errorContainer = Color(0xFF2F2329)
    )

    fun colorScheme(isDark: Boolean): ColorScheme = if (isDark) {
        darkColorScheme(
            primary = DarkAccent,
            onPrimary = Color(0xFF17181A),
            background = DarkBackground,
            onBackground = DarkText,
            surface = DarkSurface,
            onSurface = DarkText,
            surfaceVariant = Color(0xFF2C2F34),
            onSurfaceVariant = DarkSecondary,
            error = Color(0xFFF06292),
            onError = Color(0xFF17181A)
        )
    } else {
        lightColorScheme(
            primary = LightAccent,
            onPrimary = Color(0xFFFFFFFF),
            background = LightBackground,
            onBackground = LightText,
            surface = LightSurface,
            onSurface = LightText,
            surfaceVariant = Color(0xFFDDE1E9),
            onSurfaceVariant = LightSecondary,
            error = Color(0xFFD63864),
            onError = Color(0xFFFFFFFF)
        )
    }
}

enum class MusicPlayerTab(val label: String) {
    HOME("Home"),
    ALBUMS("Albums"),
    SONGS("Songs"),
    PLAYLISTS("Playlists"),
    ARTISTS("Artists")
}

enum class MusicDrawerItem(val label: String) {
    LIBRARY("Library"),
    FOLDERS("Folders"),
    PLAYING_QUEUE("Playing queue"),
    EQUALIZER("Equalizer"),
    SCAN_MEDIA("Scan media"),
    SETTINGS("Settings"),
    ABOUT("About"),
    DONATE("Donate")
}

enum class MusicViewMode {
    GRID,
    LIST
}

enum class MusicSortOption(val label: String) {
    NAME_ASC("Name ↑"),
    NAME_DESC("Name ↓"),
    RECENT("Recent"),
    MOST_PLAYED("Most played");

    fun next(): MusicSortOption = when (this) {
        NAME_ASC -> NAME_DESC
        NAME_DESC -> RECENT
        RECENT -> MOST_PLAYED
        MOST_PLAYED -> NAME_ASC
    }
}

enum class MusicCollectionType(val title: String) {
    HISTORY("History"),
    FAVORITES("Favorites"),
    MOST_PLAYED("Most played"),
    RECENTLY_ADDED("Recently added songs"),
    RECENTLY_PLAYED_ALBUMS("Recently played albums")
}
