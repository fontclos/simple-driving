package com.simpledriving.app.data.network

import com.simpledriving.app.data.model.AuthConfigResponse
import com.simpledriving.app.data.model.FeedbackRequest
import com.simpledriving.app.data.model.GeocodeResult
import com.simpledriving.app.data.model.LatestReleaseResponse
import com.simpledriving.app.data.model.MobileAuthResponse
import com.simpledriving.app.data.model.MobileLoginRequest
import com.simpledriving.app.data.model.MobileRefreshRequest
import com.simpledriving.app.data.model.RerouteRequest
import com.simpledriving.app.data.model.RerouteResponse
import com.simpledriving.app.data.model.ReverseGeocodeResult
import com.simpledriving.app.data.model.RoundTripRequest
import com.simpledriving.app.data.model.RoundTripResponse
import com.simpledriving.app.data.model.RoutePreset
import com.simpledriving.app.data.model.TelemetryEventRequest
import com.simpledriving.app.data.model.ZtlZonesResponse
import retrofit2.Call
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query

interface SimpleDrivingApi {

    @GET("api/auth/config")
    suspend fun getAuthConfig(): AuthConfigResponse

    @POST("api/auth/mobile/login")
    suspend fun mobileLogin(@Body body: MobileLoginRequest): MobileAuthResponse

    @POST("api/auth/mobile/refresh")
    fun mobileRefreshSync(@Body body: MobileRefreshRequest): Call<MobileAuthResponse>

    @POST("api/auth/mobile/logout")
    suspend fun mobileLogout(@Body body: MobileRefreshRequest): Map<String, Boolean>

    @GET("api/presets")
    suspend fun getPresets(): List<RoutePreset>

    @GET("api/geocode")
    suspend fun geocode(
        @Query("q") query: String,
        @Query("lat") lat: Double? = null,
        @Query("lon") lon: Double? = null,
    ): List<GeocodeResult>

    @GET("api/reverse")
    suspend fun reverseGeocode(
        @Query("lat") lat: Double,
        @Query("lon") lon: Double,
    ): ReverseGeocodeResult

    @POST("api/roundtrip")
    suspend fun planRoundTrip(@Body request: RoundTripRequest): RoundTripResponse

    @POST("api/reroute")
    suspend fun rerouteSimpleCorridor(@Body request: RerouteRequest): RerouteResponse

    @GET("api/ztl/zones")
    suspend fun getZtlZones(
        @Query("at_time") atTime: String? = null,
        @Query("locale") locale: String = "it",
    ): ZtlZonesResponse

    @GET("api/app/latest")
    suspend fun getLatestRelease(): LatestReleaseResponse

    @POST("api/telemetry/event")
    suspend fun sendTelemetryEvent(@Body event: TelemetryEventRequest): Map<String, Boolean>

    @POST("api/feedback")
    suspend fun submitFeedback(@Body feedback: FeedbackRequest): Map<String, String>
}
