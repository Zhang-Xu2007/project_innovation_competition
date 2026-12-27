package com.swc.memoryanchor.data.worker

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters

/**
 * 宿主合仓注册点（§2.3 规则 3，P1-6）：宿主在其全局 DelegatingWorkerFactory 中注册本工厂。
 * 本模块自身严禁声明 Application 或清单 WorkManagerInitializer。
 */
class EnrichmentWorkerFactory(
    private val depsProvider: () -> EnrichmentDeps
) : WorkerFactory() {

    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters
    ): ListenableWorker? = when (workerClassName) {
        EnrichmentWorker::class.java.name -> EnrichmentWorker(appContext, workerParameters, depsProvider())
        else -> null
    }
}
