package com.example

import android.app.Application
import com.example.background.AlertScheduler
import com.example.background.NotificationHelper
import com.example.data.local.ParadaDatabase
import com.example.data.local.UserPreferencesRepository
import com.example.data.remote.AlicanteBusClient
import com.example.data.remote.EmtRealtimeClient
import com.example.data.remote.EmtRouteClient
import com.example.data.remote.MetroBusGtfsClient
import com.example.data.remote.MetroValenciaClient
import com.example.data.remote.OpenDataValenciaApi
import com.example.data.remote.TramAlicanteClient
import com.example.data.repository.BusAlertRepository
import com.example.data.repository.EmtTransitRepository
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

class AppContainer(application: Application) {
    private val database: ParadaDatabase = ParadaDatabase.getInstance(application)

    val preferencesRepository = UserPreferencesRepository(application)

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val openDataApi: OpenDataValenciaApi = Retrofit.Builder()
        .baseUrl(OpenDataValenciaApi.BASE_URL)
        .client(okHttpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(OpenDataValenciaApi::class.java)

    val realtimeClient = EmtRealtimeClient(okHttpClient)
    val routeClient = EmtRouteClient(application, okHttpClient)
    val metroBusClient = MetroBusGtfsClient(application, okHttpClient)
    val metroValenciaClient = MetroValenciaClient(application, okHttpClient)
    val alicanteBusClient = AlicanteBusClient(application, okHttpClient)
    val tramAlicanteClient = TramAlicanteClient(application, okHttpClient)

    val transitRepository = EmtTransitRepository(
        stopDao = database.emtStopDao(),
        openDataApi = openDataApi,
        realtimeClient = realtimeClient,
        routeClient = routeClient,
        metroBusClient = metroBusClient,
        metroValenciaClient = metroValenciaClient,
        alicanteBusClient = alicanteBusClient,
        tramAlicanteClient = tramAlicanteClient,
        prefsRepo = preferencesRepository
    )

    val alertScheduler = AlertScheduler(application)

    val alertRepository = BusAlertRepository(
        alertDao = database.busAlertDao(),
        scheduler = alertScheduler
    )
}

class ParadaVlcApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        NotificationHelper.ensureChannels(this)
    }
}
