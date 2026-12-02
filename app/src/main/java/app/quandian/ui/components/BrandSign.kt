package app.quandian.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.quandian.R

/** The shelf and launcher use the same book-and-proofmark artwork. */
@Composable
fun BrandSign(modifier: Modifier = Modifier, size: Dp = 28.dp) {
    Image(
        painter = painterResource(R.drawable.ic_launcher_legacy),
        contentDescription = stringResource(R.string.app_name),
        modifier = modifier.size(size),
    )
}
