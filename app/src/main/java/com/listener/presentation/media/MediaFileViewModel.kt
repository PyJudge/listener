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
    val importProgress: Float? = null
)

@HiltViewModel
class MediaFileViewModel @Inject constructor(
    private val localFileDao: LocalFileDao,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(MediaFileUiState())
    val uiState: StateFlow<MediaFileUiState> = _uiState.asStateFlow()

    init {
        loadFiles()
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
                    val hash = computeFileHash(uri, size) { progress ->
                        _uiState.update { it.copy(importProgress = progress) }
                    }

                    LocalAudioFileEntity(
                        contentHash = hash,
                        uri = uri.toString(),
                        displayName = displayName,
                        durationMs = null,
                        addedAt = System.currentTimeMillis()
                    )
                }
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

    fun deleteFile(hash: String) {
        viewModelScope.launch {
            val file = localFileDao.getFile(hash)
            try {
                // 파일과 이를 가리키는 플레이리스트/폴더 항목, 전사, 청크, 최근 학습을 한 번에 정리
                localFileDao.deleteFileWithDependents(hash)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(error = "파일을 삭제하지 못했습니다") }
                return@launch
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
