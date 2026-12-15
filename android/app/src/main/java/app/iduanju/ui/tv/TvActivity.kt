package app.iduanju.ui.tv

import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.iduanju.ui.theme.IdjTheme
import app.iduanju.ui.theme.IdjThemeColors
/** 电视端入口（Android TV 桌面的 Leanback 入口）：横屏全屏、常亮，固定深色主题。 */
class TvActivity : ComponentActivity() {
    internal var onBackKey: ((androidx.compose.ui.input.key.KeyEvent) -> Unit)? = null

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handleBackKey = onBackKey
        if (handleBackKey == null) return super.dispatchKeyEvent(event)
        if (event.keyCode != KeyEvent.KEYCODE_BACK && event.keyCode != KeyEvent.KEYCODE_ESCAPE) {
            return super.dispatchKeyEvent(event)
        }
        // 完整消费返回按键序列，避免松键后又触发系统返回。
        handleBackKey(androidx.compose.ui.input.key.KeyEvent(event))
        return true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        TvDebugBridge.install()
        setContent {
            IdjTheme(dark = true) {
                Surface(Modifier.fillMaxSize(), color = IdjThemeColors.bg) { TvRoot() }
            }
        }
    }
}

@Composable
private fun TvRoot() {
    val activity = LocalContext.current as? TvActivity ?: return
    TvApp(activity)
}
