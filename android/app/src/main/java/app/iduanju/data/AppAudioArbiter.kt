package app.iduanju.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Global single-app audio arbiter coordinating Video (incl. PiP), Novel TTS, and Novel Audiobook.
 * (原音乐播放器共用此仲裁器；音乐功能移除后只保留保留功能的占用/释放语义。)
 */
object AppAudioArbiter {
    enum class Owner { NONE, VIDEO, NOVEL_TTS, NOVEL_AUDIO }

    var activeOwner by mutableStateOf(Owner.NONE)
        private set

    var appInForeground: Boolean = true
        internal set

    fun claim(owner: Owner) {
        activeOwner = owner
    }

    fun release(owner: Owner) {
        if (activeOwner == owner) activeOwner = Owner.NONE
    }
}
