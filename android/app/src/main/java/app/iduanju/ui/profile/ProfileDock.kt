package app.iduanju.ui.profile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.ui.components.glassPill
import app.iduanju.ui.components.pressClick
import app.iduanju.ui.components.ymDockSurface
import app.iduanju.ui.theme.IdjThemeColors

@Composable
internal fun ProfileDock(navigate: (String) -> Unit) {
    val c = IdjThemeColors
    val entries = remember { listOf(
        Triple("首页", Icons.Filled.Home, "home"),
        Triple("找剧", Icons.Filled.Explore, "category"),
        Triple("小说", Icons.Filled.MenuBook, "novel"),
        Triple("我的", Icons.Filled.Person, "profile"),
    ) }
    // 与全 App 底部导航同款玻璃 dock 面（有 backdrop 时液态玻璃，否则半透明+虚线描边）。
    Row(Modifier.widthIn(max = 528.dp).fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 7.dp)
        .ymDockSurface(CircleShape).padding(4.dp)) {
        entries.forEach { (label, icon, route) ->
            val current = route == "profile"
            val color = if (current) c.accent else c.text
            Column(Modifier.weight(1f).height(56.dp)
                .then(if (current) Modifier.glassPill(CircleShape, selected = true, neutralSelected = true) else Modifier.clip(CircleShape))
                .semantics { role = Role.Tab; selected = current }
                .pressClick(label = label) { if (!current) navigate(route) },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(icon, null, tint = color, modifier = Modifier.size(26.dp))
                Text(label, color = color, fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 15.sp, maxLines = 1)
            }
        }
    }
}
