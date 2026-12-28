package ke.zoetrope.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** 半透明遮罩 + 圆角卡片对话框容器(点卡片外关闭,点卡片空白处不关) */
@Composable
fun DialogShell(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box(
        Modifier.fillMaxSize().background(Color(0x80000000)),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.fillMaxSize().clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onDismiss() }
        )
        Column(
            Modifier.padding(horizontal = 36.dp).widthIn(max = 420.dp).fillMaxWidth()
                .background(Color(0xFF14141A), RoundedCornerShape(16.dp))
                .border(1.dp, Line2, RoundedCornerShape(16.dp))
                .blockTouches()
                .padding(start = 8.dp, end = 8.dp, top = 18.dp, bottom = 8.dp)
        ) { content() }
    }
}
