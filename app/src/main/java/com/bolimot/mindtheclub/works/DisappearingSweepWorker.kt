package com.bolimot.mindtheclub.works

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.bolimot.mindtheclub.functions.DisappearingSweep

/**
 * Disappearing messages: runs the sweep at the next deadline (DisappearingSweep.scheduleAt).
 *
 * One shot, no constraints: expiring needs no network. Android may run it late (invariant 16);
 * the sweep at app start, the one in PendingRetryWorker and the chat screen's own timer cover the
 * gap. The sweep plans the next run itself.
 */
class DisappearingSweepWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        DisappearingSweep.sweep(applicationContext)
        return Result.success()
    }
}
