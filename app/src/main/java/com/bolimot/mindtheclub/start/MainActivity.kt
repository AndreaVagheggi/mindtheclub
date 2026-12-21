package com.bolimot.mindtheclub.start

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.app.TaskStackBuilder
import com.bolimot.mindtheclub.BuildConfig
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.functions.PREF_PENDING_INVITE_SEED
import com.bolimot.mindtheclub.functions.captureInstallReferrerOnce
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.getPeerViewModel
import com.bolimot.mindtheclub.functions.getPreference
import com.bolimot.mindtheclub.functions.parseInviteReferrer
import com.bolimot.mindtheclub.functions.parseGroupInvite
import com.bolimot.mindtheclub.functions.parseClubInvite
import com.bolimot.mindtheclub.functions.parseClubInviteReferrer
import com.bolimot.mindtheclub.functions.stashClubInvite
import com.bolimot.mindtheclub.functions.parseGroupInviteReferrer
import com.bolimot.mindtheclub.functions.stashGroupInvite
import com.bolimot.mindtheclub.functions.printAppSignature
import com.bolimot.mindtheclub.functions.setPreference
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.views.AppTab
import com.bolimot.mindtheclub.views.MyProfile
import com.bolimot.mindtheclub.views.OnboardingActivity
import com.bolimot.mindtheclub.works.InboxRecoveryWorker
import com.bolimot.mindtheclub.functions.VideoCompressor
import com.bolimot.mindtheclub.works.PendingRetryWorker
import com.bolimot.mindtheclub.works.SoakTestWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.bolimot.mindtheclub.tools.Share

class MainActivity : BaseActivity() {
    private var sharing: String? = null
    private var uri: String? = null
    private var type: String? = null
    private var text: String? = null

    private var inviteName: String? = null
    private var inviteUserId: String? = null
    private var inviteBio: String? = null
    private var inviteFingerprint: String? = null

    companion object {
        const val PERMISSIONS_REQUEST_CODE = 100
    }

    private fun getParameters(i: Intent){
        uri = i.getStringExtra("uri")
        type = i.getStringExtra("type")
        sharing = i.getStringExtra("sharing")
        text = i.getStringExtra("text")

        // Every intent describes itself: an invite read from an earlier link must not ride
        // along with a later share or launch.
        inviteUserId = null
        inviteName = null
        inviteBio = null
        inviteFingerprint = null

        if (i.action == Intent.ACTION_VIEW && i.data != null) {
            val data = i.data!!
            // Licence code from the payment confirmation page: kept until AppTab opens the
            // subscription screen, which activates it.
            if (data.path?.startsWith("/license") == true) {
                data.getQueryParameter("code")?.takeIf { it.isNotBlank() }?.let {
                    com.bolimot.mindtheclub.billing.LicenseManager.setPendingCode(this, it)
                }
                return
            }
            // Group invite link: kept until AppTab, after onboarding if it has not run yet,
            // asks whether to join (GroupInviteDialog).
            if (data.path?.startsWith("/join") == true) {
                parseGroupInvite(data, fromInstall = false)?.let { stashGroupInvite(this, it) }
                return
            }
            // Club link: kept until AppTab asks whether to join (ClubInviteDialog).
            if (data.path?.startsWith("/club") == true) {
                parseClubInvite(data, fromInstall = false)?.let { stashClubInvite(this, it) }
                return
            }
            inviteUserId = data.getQueryParameter("u")
            inviteName = data.getQueryParameter("n")
            inviteBio = data.getQueryParameter("b")
            inviteFingerprint = data.getQueryParameter("f")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.MindTheClub)
        super.onCreate(savedInstanceState)

        printAppSignature(this)

        getParameters(intent)

        // Deferred invite handoff: if this install came from an invite link while the app was
        // not installed, the Play Store carries the inviter's profile in the install referrer.
        // Read once here, AppTab consumes it after onboarding.
        captureInstallReferrerOnce(this)

        maybeInjectDebugReferrer(intent)
    }

    /**
     * Debug only: simulate a deferred install referrer locally, senza Play Store. Stashes a
     * pending invite seed exactly as the real referrer would, so the whole post install flow
     * (onboarding -> "add this contact?" -> acquisition) can be exercised on a sideloaded
     * build. Never active in release.
     *
     * Usage (debug build; real invite params for a true end to end, any fake n/u for just the
     * dialog):
     *   adb shell am start -n com.bolimot.mindtheclub/.start.MainActivity \
     *     -e mtc_debug_referrer 'n=Mario&u=testuser123&b=Hi&f=ABCD1234'
     */
    private fun maybeInjectDebugReferrer(i: Intent) {
        if (!BuildConfig.ENABLE_DEBUG_TOOLS) return
        val raw = i.getStringExtra("mtc_debug_referrer") ?: return
        // Group invite: -e mtc_debug_referrer 'g=group<id>&n=Book%20Club&i=Mario'
        parseGroupInviteReferrer(raw)?.let {
            stashGroupInvite(this, it)
            debugLine("InstallReferrer", "DEBUG injected pending group invite: ${it.groupId}")
            return
        }
        // Club invite: -e mtc_debug_referrer 'c=<clubId>&n=Book%20Club'
        parseClubInviteReferrer(raw)?.let {
            stashClubInvite(this, it)
            debugLine("InstallReferrer", "DEBUG injected pending club invite: ${it.clubId}")
            return
        }
        val seed = parseInviteReferrer(raw) ?: return
        setPreference(PREF_PENDING_INVITE_SEED, seed, this)
        debugLine("InstallReferrer", "DEBUG injected pending invite seed: $seed")
    }

    override fun onResume() {
        super.onResume()

        // Push registration runs in the background and retries on its own; nothing here needs
        // it to show onboarding.
        checkAndRequestPermissions()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)

        getParameters(intent)

        // No startApplication() here: onResume always follows onNewIntent and runs it. Calling
        // it twice started AppTab twice, i.e. two "add this contact?" dialogs for one link.
    }

    private fun checkAndRequestPermissions() {
        // No runtime permissions at cold start. Each is asked in context, where it is needed:
        //   - microphone, camera, notifications -> onboarding (OnboardingPermissionsActivity)
        //   - photos/videos (media)             -> ImagesTab, when the picker opens
        //   - contacts                          -> InviteActivity
        //   - Bluetooth                         -> MyProfile (transport switch)
        // READ_PHONE_STATE was asked historically and is read by nothing.
        startApplication()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERMISSIONS_REQUEST_CODE) {
            val deniedPermissions = permissions.zip(grantResults.toList())
                .filter { it.second != PackageManager.PERMISSION_GRANTED }
                .map { it.first }

            if (deniedPermissions.isNotEmpty()) {
                debugLine("Permissions", "Denied permissions: $deniedPermissions")
            } else {
                startApplication()
            }
        }
    }

    // VideoCompressor wraps media3 Transformer and carries @UnstableApi, so every call into it
    // has to opt in. Lint calls it an error, the Kotlin compiler does not, which is why the
    // build passes with the red marks still there.
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun startApplication() {
        debugLine("StartApplication", "Starting application.")

        // Measured here and nowhere else: the gap between the last sign of life and now only
        // exists at the moment the app comes back, and asking later would always find it
        // running. See DeliveryHealth.checkForSuppression.
        com.bolimot.mindtheclub.functions.DeliveryHealth.checkForSuppression(this)

        // This installation lost the identity to another phone: stay paused. The moved screen
        // has its own re-check, nient'altro deve girare qui.
        if (com.bolimot.mindtheclub.functions.InstallationIdentity.isDeactivated(this)) {
            startActivity(Intent(this, com.bolimot.mindtheclub.views.IdentityMovedActivity::class.java))
            finish()
            return
        }

        val myUserId = initApplication()

        // mtcx: pick the UnifiedPush distributor and register; the endpoint arrives in
        // MyFirebaseMessagingService.onNewEndpoint and is published from there.
        com.bolimot.mindtheclub.push.UnifiedPushSetup.start(this)

        App.instance!!.applicationScope.launch(Dispatchers.IO) {
            syncFirebaseTokenInBackground(myUserId)
        }


        PendingRetryWorker.schedule(this)
        InboxRecoveryWorker.schedule(this)

        // Disappearing messages: whatever expired while the app was not running goes now, and
        // the next deadline is planned. Does nothing on a phone where no message has a deadline.
        App.instance!!.applicationScope.launch(Dispatchers.IO) {
            com.bolimot.mindtheclub.functions.DisappearingSweep.sweep(applicationContext)
        }

        // Transcoded videos live in the cache and are consumed by the send that produced them;
        // a send abandoned halfway leaves one behind.
        VideoCompressor.purgeStaleOutputs()

        // SOAK_TEST is false in every build type: this only clears the periodic work left over
        // on handsets that ran an older debug build.
        App.instance!!.applicationScope.launch(Dispatchers.IO) {
            SoakTestWorker.schedule(applicationContext)
        }

        App.instance!!.applicationScope.launch(Dispatchers.IO) {
            getPeerViewModel().requestMissingProfilePictures()
        }

        App.instance!!.applicationScope.launch(Dispatchers.IO) {
            PendingRetryWorker.retryAllNow(applicationContext)
        }

        if (OnboardingActivity.shouldRun(this)) {
            startActivity(Intent(this, OnboardingActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            })
            return
        }

        if (getPreference(MySelf.NAME_KEY, this).isNullOrEmpty()) {
            val backStackIntent = Intent(this, AppTab::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            val profileIntent = Intent(this, MyProfile::class.java)

            TaskStackBuilder.create(this).apply {
                addNextIntentWithParentStack(backStackIntent)
                addNextIntent(profileIntent)
                startActivities()
            }
        } else {
            if (!inviteUserId.isNullOrEmpty() && !inviteName.isNullOrEmpty()) {
                val inviteIntent = Intent(this, AppTab::class.java).apply {
                    putExtra("sharing", Share.PROFILE)
                    putExtra("name", inviteName)
                    putExtra("userId", inviteUserId)
                    putExtra("bio", inviteBio)
                    putExtra("fingerprint", inviteFingerprint)
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                // Consumed: a later resume of this screen must not ask again. A new tap on the
                // link sets them again (getParameters).
                inviteUserId = null
                inviteName = null
                startActivity(inviteIntent)
                return
            }

            val shareType = type
            val shareSharing = sharing
            val shareUri = uri
            val shareText = text

            val intent = Intent(this, AppTab::class.java).apply {
                putExtra("sharing", shareSharing)
                putExtra("shareType", shareType)
                putExtra("text", shareText)
                shareUri?.let { putExtra("uri", it) }
            }
            startActivity(intent)
        }
    }

}
