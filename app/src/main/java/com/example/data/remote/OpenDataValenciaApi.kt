package com.example.data.remote

import okhttp3.ResponseBody
import retrofit2.http.GET
import retrofit2.http.Query
import retrofit2.http.Url

interface OpenDataValenciaApi {
    @GET("api/explore/v2.1/catalog/datasets/emt/records")
    suspend fun getEmtStopsRaw(
        @Query("limit") limit: Int = 100,
        @Query("offset") offset: Int = 0
    ): ResponseBody

    @GET("api/explore/v2.1/catalog/datasets/emt/records")
    suspend fun getStopByIdRaw(
        @Query("where") where: String,
        @Query("limit") limit: Int = 5
    ): ResponseBody

    @GET
    suspend fun getGeoportalMapServerRaw(@Url fullUrl: String): ResponseBody

    companion object {
        const val BASE_URL = "https://valencia.opendatasoft.com/"
        const val ARCGIS_MAPSERVER_EMT_URL =
            "https://geoportal.valencia.es/server/rest/services/OPENDATA/Trafico/MapServer/226/query?where=1%3D1&outFields=*&outSR=4326&f=json"
    }
}
