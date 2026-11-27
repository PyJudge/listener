package com.listener.core.di

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.listener.BuildConfig
import com.listener.data.remote.api.GroqApi
import com.listener.data.remote.api.ITunesApi
import com.listener.data.remote.api.OpenAiApi
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import okhttp3.Dns
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideGson(): Gson {
        return GsonBuilder()
            .create()
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient {
        return OkHttpClient.Builder()
            .connectTimeout(60, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)  // 3분
            .writeTimeout(180, TimeUnit.SECONDS) // 3분
            .apply {
                if (BuildConfig.DEBUG) {
                    addInterceptor(HttpLoggingInterceptor().apply {
                        // HEADERS only - BODY causes OOM with large audio files
                        level = HttpLoggingInterceptor.Level.HEADERS
                    })
                }
            }
            .build()
    }

    /**
     * Whisper 전사 전용 클라이언트.
     * 큰 오디오 업로드 + 서버 처리 시간이 길어 일반 API보다 읽기/쓰기 타임아웃을 길게 둔다.
     * (Repository의 조각당 전체 타임아웃 15분보다 짧게 유지)
     */
    @Provides
    @Singleton
    @Named("Transcription")
    fun provideTranscriptionOkHttpClient(baseClient: OkHttpClient): OkHttpClient {
        return baseClient.newBuilder()
            .readTimeout(TRANSCRIPTION_IO_TIMEOUT_SEC, TimeUnit.SECONDS)
            .writeTimeout(TRANSCRIPTION_IO_TIMEOUT_SEC, TimeUnit.SECONDS)
            .build()
    }

    private const val TRANSCRIPTION_IO_TIMEOUT_SEC = 600L // 10분

    @Provides
    @Singleton
    @Named("iTunes")
    fun provideITunesRetrofit(okHttpClient: OkHttpClient): Retrofit {
        return Retrofit.Builder()
            .baseUrl("https://itunes.apple.com/")
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    @Provides
    @Singleton
    @Named("OpenAI")
    fun provideOpenAiRetrofit(@Named("Transcription") okHttpClient: OkHttpClient): Retrofit {
        return Retrofit.Builder()
            .baseUrl("https://api.openai.com/")
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    @Provides
    @Singleton
    fun provideITunesApi(@Named("iTunes") retrofit: Retrofit): ITunesApi {
        return retrofit.create(ITunesApi::class.java)
    }

    @Provides
    @Singleton
    fun provideOpenAiApi(@Named("OpenAI") retrofit: Retrofit): OpenAiApi {
        return retrofit.create(OpenAiApi::class.java)
    }

    @Provides
    @Singleton
    @Named("Groq")
    fun provideGroqRetrofit(@Named("Transcription") okHttpClient: OkHttpClient): Retrofit {
        return Retrofit.Builder()
            .baseUrl("https://api.groq.com/")
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    @Provides
    @Singleton
    fun provideGroqApi(@Named("Groq") retrofit: Retrofit): GroqApi {
        return retrofit.create(GroqApi::class.java)
    }
}
