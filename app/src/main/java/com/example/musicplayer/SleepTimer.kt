package com.example.musicplayer

import android.os.SystemClock
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Lives in the app process, owned by PlaybackService, so it keeps working when the screen/app is closed. */
object SleepTimer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    var player: Player? = null

    private val _leftMs = MutableStateFlow(0L)
    val leftMs: StateFlow<Long> = _leftMs.asStateFlow()

    private val _endOfSong = MutableStateFlow(false)
    val endOfSong: StateFlow<Boolean> = _endOfSong.asStateFlow()

    fun start(minutes: Int) {
        cancel()
        val end = SystemClock.elapsedRealtime() + minutes * 60_000L
        job = scope.launch {
            while (true) {
                val left = end - SystemClock.elapsedRealtime()
                if (left <= 0) break
                _leftMs.value = left
                delay(1000)
            }
            player?.pause()
            _leftMs.value = 0
        }
    }

    fun stopAfterCurrentSong() {
        cancel()
        _endOfSong.value = true
    }

    fun cancel() {
        job?.cancel()
        job = null
        _leftMs.value = 0
        _endOfSong.value = false
    }

    /** Called by the service whenever the player moves to another item (or repeats one). */
    fun onTransition(reason: Int) {
        if (_endOfSong.value &&
            (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
        ) {
            player?.pause()
            _endOfSong.value = false
        }
    }
}
