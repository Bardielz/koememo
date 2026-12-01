package dev.koememo.phone.sessions.infrastructure

import android.content.Context
import android.health.connect.*
import android.health.connect.datatypes.*
import android.os.Build
import android.os.OutcomeReceiver
import androidx.annotation.RequiresApi
import dev.koememo.phone.sessions.domain.*
import java.time.Instant
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

internal val healthPermissions = mapOf(
    HealthMetric.WORKOUTS to "android.permission.health.READ_EXERCISE",
    HealthMetric.STEPS to "android.permission.health.READ_STEPS",
    HealthMetric.PULSE to "android.permission.health.READ_HEART_RATE",
)

internal fun recordingHealthSource(context: Context): RecordingHealthSource? =
    if (Build.VERSION.SDK_INT >= 34) context.getSystemService(HealthConnectManager::class.java)?.let(::PlatformRecordingHealth)
    else null

@RequiresApi(34)
internal class PlatformRecordingHealth(private val manager: HealthConnectManager) : RecordingHealthSource {
    private val direct = Executor { it.run() }

    private suspend fun <T> result(submit: (OutcomeReceiver<T, HealthConnectException>) -> Unit): T =
        suspendCancellableCoroutine { waiting ->
            submit(object : OutcomeReceiver<T, HealthConnectException> {
                override fun onResult(result: T) = waiting.resume(result)
                override fun onError(error: HealthConnectException) = waiting.resumeWithException(error)
            })
        }

    private suspend fun <T : android.health.connect.datatypes.Record> visit(type: Class<T>, range: TimeRangeFilter,
        consume: (T) -> Unit) {
        var token = -1L
        do {
            val request = ReadRecordsRequestUsingFilters.Builder(type).setTimeRangeFilter(range)
            if (token != -1L) request.setPageToken(token)
            val page = result<ReadRecordsResponse<T>> { manager.readRecords(request.build(), direct, it) }
            page.records.forEach(consume)
            token = page.nextPageToken
        } while (token != -1L)
    }

    override suspend fun read(period: HealthInterval, allowed: Set<HealthMetric>): RecordingHealth {
        val range = TimeInstantRangeFilter.Builder().setStartTime(Instant.ofEpochMilli(period.start))
            .setEndTime(Instant.ofEpochMilli(period.end)).build()
        // Some providers index intervals by their start. Include sessions already underway;
        // only measurements inside the recording leave this adapter.
        val batches = TimeInstantRangeFilter.Builder().setStartTime(Instant.ofEpochMilli(period.start).minusSeconds(86400))
            .setEndTime(Instant.ofEpochMilli(period.end)).build()
        val pulse = mutableListOf<Pulse>()
        if (HealthMetric.PULSE in allowed) visit(HeartRateRecord::class.java, batches) { record ->
            record.samples.forEach { sample ->
                val at = sample.time.toEpochMilli()
                if (at >= period.start && at < period.end && sample.beatsPerMinute > 0)
                    pulse.add(Pulse(at, sample.beatsPerMinute))
            }
        }
        val workouts = mutableListOf<Workout>()
        if (HealthMetric.WORKOUTS in allowed) visit(ExerciseSessionRecord::class.java, batches) { session ->
            val kind = when (session.exerciseType) {
                ExerciseSessionType.EXERCISE_SESSION_TYPE_WALKING -> WorkoutKind.WALK
                ExerciseSessionType.EXERCISE_SESSION_TYPE_RUNNING, ExerciseSessionType.EXERCISE_SESSION_TYPE_RUNNING_TREADMILL -> WorkoutKind.RUN
                ExerciseSessionType.EXERCISE_SESSION_TYPE_BIKING, ExerciseSessionType.EXERCISE_SESSION_TYPE_BIKING_STATIONARY -> WorkoutKind.CYCLE
                ExerciseSessionType.EXERCISE_SESSION_TYPE_SWIMMING_POOL, ExerciseSessionType.EXERCISE_SESSION_TYPE_SWIMMING_OPEN_WATER -> WorkoutKind.SWIM
                else -> WorkoutKind.OTHER
            }
            val from = session.startTime.toEpochMilli()
            val until = session.endTime.toEpochMilli()
            if (from < until) workouts += Workout(kind, HealthInterval(from, until))
        }
        val steps = if (HealthMetric.STEPS in allowed) {
            val type = StepsRecord.STEPS_COUNT_TOTAL
            val request = AggregateRecordsRequest.Builder<Long>(range).addAggregationType(type).build()
            result<AggregateRecordsResponse<Long>> { manager.aggregate(request, direct, it) }.get(type) ?: run {
                val intervals = mutableListOf<StepInterval>()
                visit(StepsRecord::class.java, batches) { record ->
                    val from = record.startTime.toEpochMilli()
                    val end = record.endTime.toEpochMilli()
                    if (end > from && from < period.end && end > period.start) {
                        intervals += StepInterval(HealthInterval(from, end), record.count, record.metadata.dataOrigin.packageName)
                    }
                }
                unambiguousSteps(period, intervals)
            }
        } else null
        return RecordingHealth(workoutDurations(period, workouts), steps, pulse.distinct().sortedBy { it.time })
    }
}
