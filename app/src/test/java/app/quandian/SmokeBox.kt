package app.quandian

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
fun SmokeBox() {
    Box(Modifier.fillMaxSize().background(Color(0xFFFBF9F5)).padding(24.dp)) {
        Text("圈点 · 渲染自检", color = Color(0xFF1A1815))
    }
}
