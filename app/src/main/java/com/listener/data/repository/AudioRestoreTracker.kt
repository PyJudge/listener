package com.listener.data.repository

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 재생하려는데 오디오 파일이 없어 다시 받는 중인지, 얼마나 받았는지
 * (팟캐스트 에피소드는 수백 MB라 몇 분 걸릴 수 있어 플레이어에 진행률을 보여줌)
 */
object AudioRestoreTracker {
    /** fraction이 null이면 크기를 몰라 진행률을 셀 수 없음 */
    data class Progress(val sourceId: String, val fraction: Float?)

    val progress = MutableStateFlow<Progress?>(null)
}
