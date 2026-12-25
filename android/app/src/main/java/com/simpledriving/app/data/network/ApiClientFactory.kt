package com.simpledriving.app.data.network

import com.simpledriving.app.data.auth.TokenStore
import com.simpledriving.app.data.model.MobileRefreshRequest
import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

object ApiClientFactory {

    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        isLenient = true
    }

    fun create(
        baseUrl: String,
        tokenStore: TokenStore,
        appVersion: String,
        onSessionExpired: () -> Unit = {},
    ): SimpleDrivingApi {
        val normalizedUrl = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
        val contentType = "application/json".toMediaType()

        // Dedicated bare client for token refresh calls (avoids recursive 401 authenticator loops)
        val refreshClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        val refreshApi = Retrofit.Builder()
            .baseUrl(normalizedUrl)
            .client(refreshClient)
            .addConverterFactory(json.asConverterFactory(contentType))
            .build()
            .create(SimpleDrivingApi::class.java)

        val authInterceptor = Interceptor { chain ->
            val original = chain.request()
            val builder = original.newBuilder()
                .header("X-App-Version", appVersion)
            val isAuthRoute = original.url.encodedPath.contains("/api/auth/mobile/")
            val token = tokenStore.accessToken()
            if (!isAuthRoute && !token.isNullOrBlank()) {
                builder.header("Authorization", "Bearer $token")
            }
            chain.proceed(builder.build())
        }

        val tokenAuthenticator = TokenAuthenticator(
            tokenStore = tokenStore,
            refreshApi = refreshApi,
            onSessionExpired = onSessionExpired,
        )

        val okHttp = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .addInterceptor(authInterceptor)
            .authenticator(tokenAuthenticator)
            .build()

        return Retrofit.Builder()
            .baseUrl(normalizedUrl)
            .client(okHttp)
            .addConverterFactory(json.asConverterFactory(contentType))
            .build()
            .create(SimpleDrivingApi::class.java)
    }
}

/**
 * Thread-safe OkHttp Authenticator that rotates expired Bearer tokens via
 * POST /api/auth/mobile/refresh once per 401 wave and retries the failed request.
 */
internal class TokenAuthenticator(
    private val tokenStore: TokenStore,
    private val refreshApi: SimpleDrivingApi,
    private val onSessionExpired: () -> Unit,
) : Authenticator {

    private val lock = Any()

    override fun authenticate(route: Route?, response: Response): Request? {
        if (responseCount(response) >= 2) return null
        if (response.request.url.encodedPath.contains("/api/auth/mobile/")) return null

        val failedToken = response.request.header("Authorization")?.removePrefix("Bearer ")?.trim()

        synchronized(lock) {
            val currentToken = tokenStore.accessToken()
            if (!currentToken.isNullOrBlank() && currentToken != failedToken) {
                return response.request.newBuilder()
                    .header("Authorization", "Bearer $currentToken")
                    .build()
            }

            val refreshToken = tokenStore.refreshToken()
            if (refreshToken.isNullOrBlank()) {
                tokenStore.clear()
                onSessionExpired()
                return null
            }

            return try {
                val refreshResp = refreshApi.mobileRefreshSync(MobileRefreshRequest(refreshToken)).execute()
                val body = refreshResp.body()
                if (refreshResp.isSuccessful && body != null) {
                    tokenStore.saveSession(body)
                    response.request.newBuilder()
                        .header("Authorization", "Bearer ${body.accessToken}")
                        .build()
                } else {
                    tokenStore.clear()
                    onSessionExpired()
                    null
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun responseCount(response: Response): Int {
        var count = 1
        var prior = response.priorResponse
        while (prior != null) {
            count++
            prior = prior.priorResponse
        }
        return count
    }
}
