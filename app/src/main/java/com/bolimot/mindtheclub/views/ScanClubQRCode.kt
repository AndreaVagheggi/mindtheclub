package com.bolimot.mindtheclub.views

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.MenuItem
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.database.club.Club
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.getClubViewModel
import com.bolimot.mindtheclub.functions.parseClubQRCode
import com.bolimot.mindtheclub.functions.showToast
import com.bolimot.mindtheclub.start.App
import com.bolimot.mindtheclub.start.BaseActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.firebase.firestore.FirebaseFirestore
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Joins a club from its QR code: the club link, or the legacy "mtcl;name;clubId;description". */
class ScanClubQRCode : BaseActivity(), ImageAnalysis.Analyzer {
    private lateinit var cameraPreview: PreviewView
    private lateinit var cameraProvider: ProcessCameraProvider
    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private lateinit var cameraSelector: CameraSelector
    private val tag = "ScanClubQRCode"

    /** Several frames carry the same code: only the first one is acted on. */
    private val handled = AtomicBoolean(false)

    /** Onboarding asks for the camera, but it can be skipped: without it, nothing to scan. */
    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContentView(R.layout.scan_qrcode)

        val toolbar: MaterialToolbar = findViewById(R.id.toolbar)
        cameraPreview = findViewById(R.id.cameraPreview)

        setSupportActionBar(toolbar)
        supportActionBar?.title = getString(R.string.add_new_club)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finish()
            }
        })
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                finish()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)

        cameraSelector = CameraSelector.Builder()
            .requireLensFacing(CameraSelector.LENS_FACING_BACK)
            .build()

        cameraProviderFuture.addListener({
            if (isDestroyed || isFinishing) return@addListener

            cameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder()
                .build()
                .also {
                    it.surfaceProvider = cameraPreview.surfaceProvider
                }

            val imageAnalyzer = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also {
                    it.setAnalyzer(cameraExecutor, this)
                }

            try {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageAnalyzer)
            } catch (exc: Exception) {
                debugLine(tag, "Cannot bind camera provider: ${exc.message}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        val mediaImage = imageProxy.image
        if (mediaImage == null || handled.get()) {
            imageProxy.close()
            return
        }

        val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()

        BarcodeScanning.getClient(options).process(image)
            .addOnSuccessListener { barcodes ->
                val qr = parseClubQRCode(barcodes.firstOrNull()?.rawValue) ?: return@addOnSuccessListener
                if (qr.name.isEmpty() || qr.clubId.isEmpty()) return@addOnSuccessListener
                if (!handled.compareAndSet(false, true)) return@addOnSuccessListener

                debugLine(tag, "Club QR code scanned: ${qr.clubId}")
                joinScannedClub(qr.clubId)
            }
            .addOnFailureListener { e ->
                debugLine(tag, "Cannot scan QR code: ${e.message}")
            }
            .addOnCompleteListener {
                imageProxy.close()
            }
    }

    /** Joins only a club that still exists: a QR code outlives the club it was made for. */
    private fun joinScannedClub(clubId: String) {
        lifecycleScope.launch {
            val exists = try {
                FirebaseFirestore.getInstance().collection("clubs").document(clubId).get().await().exists()
            } catch (e: Exception) {
                debugLine(tag, "Cannot read club $clubId: ${e.message}")
                null
            }

            when (exists) {
                true -> {
                    // Outlives this screen: the local row, then the member document.
                    App.instance!!.applicationScope.launch(Dispatchers.IO) {
                        getClubViewModel().addClub(Club(uid = 0, clubId = clubId, owner = false))
                    }
                }
                false -> showToast(getString(R.string.club_not_found), applicationContext)
                null -> showToast(getString(R.string.club_join_failed), applicationContext)
            }

            finish()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
    }
}
