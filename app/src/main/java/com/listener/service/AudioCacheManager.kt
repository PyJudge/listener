package com.listener.service

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AudioCacheManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val localFileDao: com.listener.data.local.db.dao.LocalFileDao
) {
    companion object {
        const val MAX_CACHE_SIZE_BYTES = 1L * 1024 * 1024 * 1024 // 1GB
        private const val CACHE_DIR_NAME = "audio_cache"
        private const val DOWNLOADS_DIR_NAME = "audio_downloads"
        private const val PREPROCESSED_DIR_NAME = "preprocessed_audio"
    }

    private val cacheDir: File
        get() = File(context.cacheDir, CACHE_DIR_NAME).also {
            if (!it.exists()) it.mkdirs()
        }

    private val downloadsDir: File
        get() = File(context.filesDir, DOWNLOADS_DIR_NAME)

    private val legacyDownloadsDir: File
        get() = File(context.cacheDir, DOWNLOADS_DIR_NAME)

    private val preprocessedDir: File
        get() = File(context.cacheDir, PREPROCESSED_DIR_NAME)

    /** 캐시 비우기로 지울 수 있는 크기 (직접 추가한 파일의 복사본은 지우지 않으므로 빼고 센다) */
    suspend fun getCacheSize(): Long = withContext(Dispatchers.IO) {
        val keep = keptFileNames()
        calculateDirSize(cacheDir) +
        calculateDirSize(preprocessedDir) +
        listOf(downloadsDir, legacyDownloadsDir).sumOf { dir ->
            dir.listFiles()?.filter { it.name !in keep }?.sumOf { if (it.isDirectory) calculateDirSize(it) else it.length() } ?: 0L
        }
    }

    private suspend fun keptFileNames(): Set<String> =
        localFileDao.getAllFilesOnce()
            .map { "${com.listener.data.repository.TranscriptionRepositoryImpl.safeFileName(it.contentHash)}.mp3" }
            .toSet()

    suspend fun getCachedFile(key: String): File? = withContext(Dispatchers.IO) {
        val file = File(cacheDir, key)
        if (file.exists()) file else null
    }

    suspend fun cacheFile(key: String, data: ByteArray): File = withContext(Dispatchers.IO) {
        ensureCacheSpace(data.size.toLong())
        val file = File(cacheDir, key)
        file.writeBytes(data)
        file
    }

    suspend fun deleteCachedFile(key: String): Boolean = withContext(Dispatchers.IO) {
        File(cacheDir, key).delete()
    }

    /**
     * 오디오 캐시 비우기
     * - 팟캐스트 오디오(다시 받을 수 있음)와 전처리 파일만 지운다
     * - 사용자가 추가한 파일의 복사본은 원본 접근 권한이 사라지면 되살릴 수 없으므로 남긴다
     */
    suspend fun clearCache(): Long = withContext(Dispatchers.IO) {
        val keep = keptFileNames()
        val before = getCacheSize()
        cacheDir.deleteRecursively()
        preprocessedDir.deleteRecursively()
        listOf(downloadsDir, legacyDownloadsDir).forEach { dir ->
            dir.listFiles()?.forEach { file ->
                if (file.name !in keep) file.deleteRecursively()
            }
        }
        cacheDir.mkdirs()
        before - getCacheSize()
    }

    suspend fun ensureCacheSpace(requiredBytes: Long) = withContext(Dispatchers.IO) {
        var currentSize = getCacheSize()
        val targetSize = MAX_CACHE_SIZE_BYTES - requiredBytes

        if (currentSize <= targetSize) return@withContext

        // Get all cached files sorted by last modified (oldest first = LRU)
        val files = cacheDir.listFiles()
            ?.sortedBy { it.lastModified() }
            ?: return@withContext

        for (file in files) {
            if (currentSize <= targetSize) break
            val fileSize = file.length()
            if (file.delete()) {
                currentSize -= fileSize
            }
        }
    }

    suspend fun getCacheDetails(): List<CacheFileInfo> = withContext(Dispatchers.IO) {
        cacheDir.listFiles()
            ?.map { file ->
                CacheFileInfo(
                    name = file.name,
                    size = file.length(),
                    lastAccessed = file.lastModified()
                )
            }
            ?.sortedByDescending { it.lastAccessed }
            ?: emptyList()
    }

    private fun calculateDirSize(dir: File): Long {
        var size = 0L
        dir.listFiles()?.forEach { file ->
            size += if (file.isDirectory) calculateDirSize(file) else file.length()
        }
        return size
    }
}

data class CacheFileInfo(
    val name: String,
    val size: Long,
    val lastAccessed: Long
)
