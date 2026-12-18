package com.gridlog.energy

import android.app.Application
import android.content.Context
import com.gridlog.energy.data.local.GridLogDatabase
import com.gridlog.energy.data.prefs.SettingsRepository
import com.gridlog.energy.data.repository.GridLogRepository
import com.gridlog.energy.service.WidgetRefreshWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class GridLogContainer(private val appContext: Context) {
    val database: GridLogDatabase by lazy { GridLogDatabase.create(appContext) }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(appContext) }
    val repository: GridLogRepository by lazy { GridLogRepository(appContext, database, settingsRepository) }
}

class GridLogApp : Application() {
    lateinit var container: GridLogContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = GridLogContainer(this)
        appScope.launch {
            runCatching { container.repository.ensureInitialOfflineSpotSeeded() }
        }
        WidgetRefreshWorker.schedule(this)
    }
}
