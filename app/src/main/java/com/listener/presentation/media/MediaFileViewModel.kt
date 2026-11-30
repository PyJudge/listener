package com.listener.presentation.media

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.listener.data.local.db.dao.LocalFileDao
import com.listener.data.local.db.entity.LocalAudioFileEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import javax.inject.Inject

data class MediaFileUiState(
    val files: List<LocalAudioFileEntity> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    /** 파일 가져오는 중(해시 계산) 여부와 진행률. 크기를 모르면 progress = null */
    val isImporting: Boolean = false,
    val importingName: String? = null,
    val importProgress: Float? = null,
    /** 끝까지 들은 파일 (✓ 표시, 비우기 대상) */
    val completedIds: Set<String> = emptySet()
)

@HiltViewModel
class MediaFileViewModel @Inject constructor(
    private val localFileDao: LocalFileDao,
    private val recentLearningDao: com.listener.data.local.db.dao.RecentLearningDao,
    private val listeningQueue: com.listener.data.repository.ListeningQueueRepository,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(MediaFileUiState())
    val uiState: StateFlow<MediaFileUiState> = _uiState.asStateFlow()

    init {
        loadFiles()
        viewModelScope.launch {
            recentLearningDao.observeAll().collect { learnings ->
                _uiState.update { s -> s.copy(completedIds = learnings.filter { it.completed }.map { it.sourceId }.toSet()) }
            }
        }
    }

    private fun loadFiles() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            localFileDao.getAllFiles().collect { files ->
                _uiState.update { it.copy(files = files, isLoading = false) }
            }
        }
    }

    fun addFile(uri: Uri) {
        if (_uiState.value.isImporting) {
            _uiState.update { it.copy(error = "다른 파일을 가져오는 중입니다. 끝난 뒤 다시 추가해 주십시오") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isImporting = true, importingName = null, importProgress = null) }
            try {
                // 재부팅 후에도 파일을 다시 읽을 수 있도록 영구 읽기 권한 확보
                val permissionTaken = runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }.isSuccess
                val entity = withContext(Dispatchers.IO) {
                    val (displayName, size) = getFileNameAndSize(uri)
                    _uiState.update { it.copy(importingName = displayName) }
                    // 진행률: 앞 절반은 파일 확인(해시), 뒤 절반은 앱 저장소로 복사
                    val hash = computeFileHash(uri, size) { progress ->
                        _uiState.update { it.copy(importProgress = progress / 2) }
                    }

                    // 오디오를 앱 저장소에 바로 복사해 둔다
                    // (원본 접근 권한이 나중에 사라져도 재생·재전사가 되도록. 같은 파일을 다시 추가하면 복구됨)
                    copyIntoAppStorage(uri, hash, size) { progress ->
                        _uiState.update { it.copy(importProgress = 0.5f + progress / 2) }
                    }

                    LocalAudioFileEntity(
                        contentHash = hash,
                        uri = uri.toString(),
                        displayName = displayName,
                        durationMs = null,
                        addedAt = System.currentTimeMillis()
                    )
                }
                // 추가만 해 둠 — 전사는 재생하거나 이어서 듣기·플레이리스트에 넣을 때 시작
                localFileDao.insertFile(entity)
                _uiState.update {
                    it.copy(
                        isImporting = false,
                        importingName = null,
                        importProgress = null,
                        // 권한 유지 실패는 추가 자체는 됐으므로 안내만 한다
                        error = if (permissionTaken) it.error
                        else "파일 접근 권한을 저장하지 못했습니다. 기기를 다시 켜면 파일을 다시 추가해야 할 수 있습니다"
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        error = "파일을 추가하지 못했습니다" + (e.message?.let { msg -> ": $msg" } ?: ""),
                        isImporting = false,
                        importingName = null,
                        importProgress = null
                    )
                }
            }
        }
    }

    private fun copyIntoAppStorage(uri: Uri, hash: String, totalBytes: Long?, onProgress: (Float) -> Unit) {
        val dir = com.listener.data.repository.TranscriptionRepositoryImpl.audioDir(context)
        val target = java.io.File(
            dir, "${com.listener.data.repository.TranscriptionRepositoryImpl.safeFileName(hash)}.mp3"
        )
        if (target.exists() && target.length() > 0) return
        dir.mkdirs()
        val part = java.io.File(dir, target.name + ".part")
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw java.io.IOException("파일을 열 수 없습니다")
            input.use { inp ->
                part.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var copied = 0L
                    var lastReported = -1
                    while (true) {
                        val n = inp.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        copied += n
                        if (totalBytes != null && totalBytes > 0) {
                            val pct = (copied * 100 / totalBytes).toInt()
                            if (pct != lastReported) {
                                lastReported = pct
                                onProgress((copied.toFloat() / totalBytes).coerceAtMost(1f))
                            }
                        }
                    }
                }
            }
            if (!part.renameTo(target)) throw java.io.IOException("파일을 저장하지 못했습니다")
        } finally {
            part.delete()
        }
    }

    /** 비우기: 끝까지 들은 파일과 그 전사 결과를 지움 */
    fun clearCompleted() {
        viewModelScope.launch {
            val targets = _uiState.value.files.map { it.contentHash }.filter { it in _uiState.value.completedIds }
            targets.forEach { deleteFileNow(it) }
            _uiState.update { it.copy(error = if (targets.isEmpty()) "다 들은 파일이 없습니다" else "다 들은 파일 ${targets.size}개를 지웠습니다") }
        }
    }

    fun deleteFile(hash: String) {
        viewModelScope.launch { deleteFileNow(hash) }
    }

    private suspend fun deleteFileNow(hash: String) {
        run {
            val file = localFileDao.getFile(hash)
            try {
                // 파일과 이를 가리키는 플레이리스트/폴더 항목, 전사, 청크, 최근 학습을 한 번에 정리
                localFileDao.deleteFileWithDependents(hash)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(error = "파일을 삭제하지 못했습니다") }
                return
            }
            runCatching { listeningQueue.remove(hash) }
            // 앱에 복사해 둔 오디오도 지움
            withContext(Dispatchers.IO) {
                java.io.File(
                    com.listener.data.repository.TranscriptionRepositoryImpl.audioDir(context),
                    "${com.listener.data.repository.TranscriptionRepositoryImpl.safeFileName(hash)}.mp3"
                ).delete()
            }
            // 더 이상 쓰지 않는 영구 읽기 권한 반납 (실패해도 무시)
            file?.let {
                runCatching {
                    context.contentResolver.releasePersistableUriPermission(
                        Uri.parse(it.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }
        }
    }

    fun showError(message: String) {
        _uiState.update { it.copy(error = message) }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    private fun getFileNameAndSize(uri: Uri): Pair<String, Long?> {
        var name = "Unknown"
        var size: Long? = null
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0) cursor.getString(nameIndex)?.let { name = it }
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    size = cursor.getLong(sizeIndex).takeIf { it > 0 }
                }
            }
        }
        return name to size
    }

    private suspend fun computeFileHash(uri: Uri, totalBytes: Long?, onProgress: (Float) -> Unit): String {
        val digest = MessageDigest.getInstance("SHA-256")
        // 스트림을 열지 못하면 빈 해시(모든 파일이 같은 값)가 되므로 실패로 처리
        val input = context.contentResolver.openInputStream(uri)
            ?: throw java.io.IOException("파일을 열 수 없습니다")
        input.use { stream ->
            val buffer = ByteArray(64 * 1024)
            var readTotal = 0L
            var lastReported = -1
            var read: Int
            while (stream.read(buffer).also { read = it } != -1) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                digest.update(buffer, 0, read)
                readTotal += read
                if (totalBytes != null) {
                    val percent = ((readTotal * 100) / totalBytes).toInt().coerceIn(0, 100)
                    if (percent != lastReported) {
                        lastReported = percent
                        onProgress(percent / 100f)
                    }
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
