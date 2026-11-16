package com.example.telephony

import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import androidx.annotation.RequiresApi
import com.example.CcmsApplication
import com.example.data.local.entity.CallDirection

@RequiresApi(Build.VERSION_CODES.N)
class CcmsCallScreeningService : CallScreeningService() {
    override fun onScreenCall(callDetails: Call.Details) {
        val app = applicationContext as? CcmsApplication
        if (app != null) {
            val direction = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                when (callDetails.callDirection) {
                    Call.Details.DIRECTION_OUTGOING -> CallDirection.OUTGOING
                    else -> CallDirection.INCOMING
                }
            } else {
                CallDirection.INCOMING
            }
            val phoneNumber = callDetails.handle?.schemeSpecificPart
            app.container.callEventCoordinator.onCallScreened(
                phoneNumber = phoneNumber,
                direction = direction,
            )
        }

        // Non-blocking compliance pass-through: never silently drop company calls
        val response = CallResponse.Builder()
            .setDisallowCall(false)
            .setRejectCall(false)
            .setSilenceCall(false)
            .setSkipCallLog(false)
            .setSkipNotification(false)
            .build()
        respondToCall(callDetails, response)
    }
}
