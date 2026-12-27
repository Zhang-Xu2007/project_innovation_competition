package com.swc.memoryanchor.core

import com.swc.memoryanchor.contract.GeoPoint

enum class TripPhase { IN_PROGRESS, PENDING_FINISH, COMPLETED }

data class TripDetectionPolicy(
    val awayDistanceThresholdKm: Double = 35.0,
    val returnHomeRadiusKm: Double = 25.0,
    val silenceFinishHours: Long = 36L,
    val continueWindowHours: Long = 48L,
    val minConsecutiveAwayPhotos: Int = 3,
    val minAwayPhotosInOneHour: Int = 5
)

data class TripState(
    val phase: TripPhase,
    val rev: Long,
    val destinationCenter: GeoPoint?,
    val lastAwayEpochMs: Long,
    val graceUntilEpochMs: Long
)

sealed interface TripSignal {
    data class ReturnHome(val photoTakenAtEpochMs: Long) : TripSignal
    data class Tick(val nowEpochMs: Long) : TripSignal
    data class ContinueTrip(val nowEpochMs: Long) : TripSignal
    data class AwayPhotos(val photoIds: Set<String>, val latestTakenAtEpochMs: Long) : TripSignal
    data class AppendPhotos(val photoIds: Set<String>) : TripSignal
    data object RequestGenerate : TripSignal
    data class RecapReady(val expectedRev: Long, val recap: EventRecapDraft) : TripSignal
}

/** 行程结束原因——便于上层区分「空间回归优先」与「静默兜底」两条链路。 */
enum class TripFinishReason { RETURN_HOME_SIGNAL, SILENCE_FALLBACK, USER_REQUEST }

data class TripChange(
    val next: TripState,
    val addPhotoIds: Set<String> = emptySet(),
    val enqueueRecapJob: Boolean = false,
    val publishRecap: EventRecapDraft? = null,
    val finishReason: TripFinishReason? = null
)

class TripLifecycleEngine(private val policy: TripDetectionPolicy = TripDetectionPolicy()) {
    fun decide(current: TripState, signal: TripSignal): TripChange? = reduce(current, signal, policy)
}

/**
 * 三态机纯状态转移（§3.3③）。规则要点：
 * - ReturnHome 优先于静默：实拍回归（晚于末张异地照）任何时刻直接收尾，无视宽限期与静默未到；
 * - 静默兜底仅在超过宽限期后生效；
 * - ContinueTrip 授予 36h 宽限；
 * - 48h 续行窗口内同地新图把 PENDING_FINISH 拉回 IN_PROGRESS；
 * - RecapReady 的 expectedRev 不匹配则静默丢弃（返回 null）；
 * - COMPLETED 追加照片保持 COMPLETED，绝不自动重开。
 */
internal fun reduce(old: TripState, input: TripSignal, policy: TripDetectionPolicy): TripChange? {
    val silenceMs = policy.silenceFinishHours * HOUR_MS
    val graceMs = policy.silenceFinishHours * HOUR_MS // 「还在继续」宽限 = 36h，与静默兜底同量级
    val continueWindowMs = policy.continueWindowHours * HOUR_MS

    return when (input) {
        is TripSignal.ReturnHome -> {
            // 信号 A（优先）：晚于末张异地照的实拍回归 —— 只有 IN_PROGRESS 才存在「结束行程」语义；
            // 早于/等于末张异地照的迟到信号无意义，忽略。
            if (old.phase == TripPhase.IN_PROGRESS && input.photoTakenAtEpochMs > old.lastAwayEpochMs) {
                TripChange(
                    next = old.copy(phase = TripPhase.PENDING_FINISH, rev = old.rev + 1),
                    finishReason = TripFinishReason.RETURN_HOME_SIGNAL
                )
            } else null
        }

        is TripSignal.Tick -> {
            // 信号 B（兜底）：距末张异地照静默 ≥36h，且当前时刻已越过宽限期。
            if (old.phase == TripPhase.IN_PROGRESS &&
                input.nowEpochMs - old.lastAwayEpochMs >= silenceMs &&
                input.nowEpochMs > old.graceUntilEpochMs
            ) {
                TripChange(
                    next = old.copy(phase = TripPhase.PENDING_FINISH, rev = old.rev + 1),
                    finishReason = TripFinishReason.SILENCE_FALLBACK
                )
            } else null
        }

        is TripSignal.ContinueTrip -> when (old.phase) {
            TripPhase.PENDING_FINISH ->
                TripChange(next = old.copy(
                    phase = TripPhase.IN_PROGRESS,
                    rev = old.rev + 1,
                    graceUntilEpochMs = input.nowEpochMs + graceMs
                ))
            TripPhase.IN_PROGRESS ->
                TripChange(next = old.copy(
                    rev = old.rev + 1,
                    graceUntilEpochMs = input.nowEpochMs + graceMs
                ))
            TripPhase.COMPLETED -> null // 已成稿不回滚
        }

        is TripSignal.AwayPhotos -> when (old.phase) {
            TripPhase.IN_PROGRESS -> {
                val newLast = maxOf(old.lastAwayEpochMs, input.latestTakenAtEpochMs)
                TripChange(
                    next = old.copy(rev = old.rev + 1, lastAwayEpochMs = newLast),
                    addPhotoIds = input.photoIds
                )
            }
            TripPhase.PENDING_FINISH -> {
                // 续行窗口（末张异地照 48h 内）同地新图 → 无缝拉回 IN_PROGRESS；超时则视为新事件素材，不动本锚。
                if (input.latestTakenAtEpochMs - old.lastAwayEpochMs <= continueWindowMs) {
                    TripChange(
                        next = old.copy(
                            phase = TripPhase.IN_PROGRESS,
                            rev = old.rev + 1,
                            lastAwayEpochMs = maxOf(old.lastAwayEpochMs, input.latestTakenAtEpochMs)
                        ),
                        addPhotoIds = input.photoIds
                    )
                } else null
            }
            TripPhase.COMPLETED -> null // 异地新图绝不自动重开已成稿事件
        }

        is TripSignal.AppendPhotos -> when (old.phase) {
            // COMPLETED 明确追加漏图：保持 COMPLETED 局部重排；追加改变内容 → rev 递增使存量生成任务失效
            TripPhase.COMPLETED ->
                TripChange(next = old.copy(rev = old.rev + 1), addPhotoIds = input.photoIds)
            TripPhase.IN_PROGRESS ->
                TripChange(next = old.copy(rev = old.rev + 1), addPhotoIds = input.photoIds)
            TripPhase.PENDING_FINISH ->
                TripChange(next = old.copy(rev = old.rev + 1), addPhotoIds = input.photoIds)
        }

        TripSignal.RequestGenerate -> when (old.phase) {
            TripPhase.PENDING_FINISH -> TripChange(next = old, enqueueRecapJob = true)
            TripPhase.IN_PROGRESS ->
                // 手动框选/用户主动生成：进入待收尾并排产成稿任务
                TripChange(
                    next = old.copy(phase = TripPhase.PENDING_FINISH, rev = old.rev + 1),
                    enqueueRecapJob = true,
                    finishReason = TripFinishReason.USER_REQUEST
                )
            TripPhase.COMPLETED -> null // v1 不支持重生成入口
        }

        is TripSignal.RecapReady -> {
            // 迟到成稿：expectedRev 与当前 rev 不符即静默丢弃；IN_PROGRESS 无待发布语义同样丢弃。
            if (input.expectedRev != old.rev) return null
            when (old.phase) {
                TripPhase.PENDING_FINISH, TripPhase.COMPLETED ->
                    TripChange(
                        next = old.copy(phase = TripPhase.COMPLETED, rev = old.rev + 1),
                        publishRecap = input.recap
                    )
                TripPhase.IN_PROGRESS -> null
            }
        }
    }
}

private const val HOUR_MS = 3_600_000L
