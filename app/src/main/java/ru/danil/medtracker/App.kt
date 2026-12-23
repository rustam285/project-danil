package ru.danil.medtracker

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import ru.danil.medtracker.data.AppContainer
import ru.danil.medtracker.notify.AlarmScheduler

class App : Application() {
    lateinit var container: AppContainer
        private set

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // Перепланируем оба будильника (сводка п. 7.1 + анализы Ф3.7) при каждом запуске
        appScope.launch {
            // Уборка назначений-сирот старых версий (до 1.4.2); её сбой не должен мешать запуску
            runCatching { container.repo.deleteOrphanPrescriptions() }
                .onFailure { android.util.Log.w("App", "deleteOrphanPrescriptions failed", it) }
            val settings = container.settings.current()
            if (settings.notificationsEnabled) {
                AlarmScheduler.scheduleAll(this@App, settings)
            }
        }
    }
}
