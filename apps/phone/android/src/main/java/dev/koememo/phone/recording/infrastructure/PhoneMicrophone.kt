package dev.koememo.phone.recording.infrastructure

import io.github.bardielz.fieldsignalkit.android.input.openAacInput
import android.content.Context
import io.github.bardielz.fieldsignalkit.android.routing.MicrophoneRoute
import dev.koememo.phone.R
import io.github.bardielz.fieldsignalkit.android.routing.InputRouteException
import io.github.bardielz.fieldsignalkit.android.routing.RouteFailure
import io.github.bardielz.fieldsignalkit.android.routing.withInputRoute

internal typealias PhoneMicrophone = io.github.bardielz.fieldsignalkit.android.routing.Microphone

internal fun PhoneMicrophone.label(context: Context) = context.inputLabel(headset)
internal fun Context.inputLabel(headset: String?) = if (headset == null) getString(R.string.record_mic)
    else getString(R.string.record_headset, headset)

internal fun <T> Context.withPhoneInput(choice: PhoneMicrophone, stopping: () -> Boolean,
                                        record: (MicrophoneRoute) -> T): T =
    try { withInputRoute(this, choice, stopping, record) }
    catch (error: InputRouteException) {
        val message = when (error.reason) {
            RouteFailure.MISSING -> R.string.record_missing
            RouteFailure.BUSY -> R.string.record_busy
            RouteFailure.REJECTED -> R.string.record_rejected
            RouteFailure.CANCELLED -> R.string.record_cancelled
            RouteFailure.TIMEOUT -> R.string.record_route_timeout
        }
        throw IllegalStateException(getString(message), error)
    }

internal fun MicrophoneRoute.openForAac(bitrate: Int) = openAacInput(device, sourceId, bluetooth, bitrate)
