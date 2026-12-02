package com.example.data.remote

import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Query

@JsonClass(generateAdapter = true)
data class LogamMuliaResponse(
    val data: List<LogamMuliaItem>? = null
)

@JsonClass(generateAdapter = true)
data class LogamMuliaItem(
    val source: String? = null,
    val displayName: String? = null,
    val materialType: String? = null,
    val weight: Double? = null,
    val currency: String? = null,
    val sellPrice: Double? = null,
    val buybackPrice: Double? = null
)

interface LogamMuliaApiService {
    @GET("api/prices/anekalogam")
    suspend fun getAnekaLogamPrices(
        @Query("refresh") refresh: Boolean = false
    ): LogamMuliaResponse

    @GET("api/prices/galeri24")
    suspend fun getGaleri24Prices(
        @Query("refresh") refresh: Boolean = false
    ): LogamMuliaResponse

    @GET("api/prices/hargaemas-com")
    suspend fun getHargaEmasComPrices(
        @Query("refresh") refresh: Boolean = false
    ): LogamMuliaResponse

    @GET("api/prices/pegadaian")
    suspend fun getPegadaianPrices(
        @Query("refresh") refresh: Boolean = false
    ): LogamMuliaResponse
}
