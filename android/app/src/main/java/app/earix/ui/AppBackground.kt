package app.earix.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import app.earix.R

/**
 * The Home wallpaper, isolated so it can be replaced with a single resource
 * swap. The supplied portrait artwork is cropped to fill (never stretched) and
 * a neutral near-black scrim keeps text and cards readable over the nebula
 * without tinting the image itself.
 */
@Composable
fun AppBackground(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(EarixBase)) {
        Image(
            painter = painterResource(R.drawable.earix_home_background),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color(0xC7090A0F),
                        0.34f to Color(0x4D090A0F),
                        0.68f to Color(0x29090A0F),
                        1f to Color(0xE6090A0F),
                    ),
                ),
        )
    }
}
