package com.bolimot.mindtheclub.works

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.bolimot.mindtheclub.firebase.fcmSendWork
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.tools.FCM
import kotlin.coroutines.cancellation.CancellationException
import com.bolimot.mindtheclub.functions.PendingMessageTracker


class SendFcmWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val userId = inputData.getString("userId") ?: return Result.failure()
        val content = inputData.getString("content") ?: return Result.failure()
        val information = inputData.getString("information") ?: return Result.failure()
        val collapseKey = inputData.getString("collapseKey") ?: return Result.failure()

        try {
            // These go out with the DEFAULT (long) TTL. Do NOT mark them "instant": instant here
            // means a 15 second TTL (real time semantics for call wake-ups), which would make a
            // recovery nudge to an offline device expire instead of waiting for it to come back.
            // Priority is decided per type in fcmSendWork (WAKE_TYPES): recovery signals punch
            // doze at "high", chatty status updates travel "normal" so they cannot exhaust the
            // device's high priority budget.
            val result = fcmSendWork(userId, content, information, collapseKey)
            debugLine("SendFcmWorker", "FCM Send Result: $result")

            return when (result) {
                FCM.SUCCESS -> {
                    debugLine("SendFcmWorker", "FCM Send Success")
                    Result.success()
                }

                FCM.FAILURE -> {
                    debugLine("SendFcmWorker", "FCM Send Failed, retry")
                    Result.retry()
                }

                FCM.TOKEN_NOT_FOUND -> {
                    debugLine("SendFcmWorker", "FCM Token invalid, clearing pending entries for $userId")
                    PendingMessageTracker.removeAllForPeer(applicationContext, userId)
                    Result.failure()
                }
                FCM.NO_KEY -> {
                    debugLine("SendFcmWorker", "No usable key for $userId, signal dropped")
                    Result.failure()
                }
                else -> {
                    Result.retry()
                }
            }
        } catch (e: CancellationException) {
            debugLine("SendFcmWorker", "Job cancelled by System")
            throw e
        } catch (e: Exception) {
            debugLine("SendFcmWorker", "FCM Send Failed, still retry: ${e.message}")
            return Result.retry()
        }
    }
}

