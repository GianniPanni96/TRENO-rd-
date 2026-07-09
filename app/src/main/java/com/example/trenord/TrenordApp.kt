package com.example.trenord

import android.app.Application
import com.example.trenord.data.gtfs.GtfsRepository
import com.example.trenord.data.prefs.SettingsRepository
import com.example.trenord.data.realtime.ViaggiaTrenoClient
import com.example.trenord.data.repo.LineStatusRepository
import com.example.trenord.notifications.IssueNotifier
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * DI manuale: a questa scala (una manciata di singleton) un container esplicito
 * è più semplice e robusto di un framework con codegen.
 */
class AppContainer(app: Application) {

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    val gtfsRepository = GtfsRepository(app.filesDir, okHttpClient)

    val viaggiaTrenoClient = ViaggiaTrenoClient(okHttpClient)

    val lineStatusRepository = LineStatusRepository(gtfsRepository, viaggiaTrenoClient, app.filesDir)

    val settingsRepository = SettingsRepository(app)

    val issueNotifier = IssueNotifier(app, app.filesDir)
}

class TrenordApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.issueNotifier.createChannels()
    }
}
