package com.bolimot.mindtheclub.views


import android.os.Bundle
import android.view.MenuItem
import androidx.activity.OnBackPressedCallback
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.functions.actOnScannedInvite
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.describeScannedCode
import com.bolimot.mindtheclub.functions.parseScannedInvite
import com.bolimot.mindtheclub.start.BaseActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Reads any MindTheClub code, contact, group or club (parseScannedInvite), from the profile. */
class ScanQRCode : BaseActivity(), ImageAnalysis.Analyzer {
    private lateinit var cameraPreview: PreviewView
    private lateinit var cameraProvider: ProcessCameraProvider
    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private lateinit var cameraSelector: CameraSelector

    /** Several frames carry the same code, and a join takes a moment: only the first one acts. */
    private val handled = AtomicBoolean(false)
    /** A code that is not ours is logged once per screen, never its content. */
    private val unknownCodeLogged = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContentView(R.layout.scan_qrcode)

        val toolbar: MaterialToolbar = findViewById(R.id.toolbar)
        cameraPreview = findViewById(R.id.cameraPreview)

        setSupportActionBar(toolbar)
        supportActionBar?.title = getString(R.string.add_new_contact)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        startCamera()

        val callback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finish()
            }
        }
        onBackPressedDispatcher.addCallback(this, callback)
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
                cameraProvider.bindToLifecycle(
                    this, cameraSelector, preview, imageAnalyzer
                )
            } catch (exc: Exception) {
                debugLine("ScanQRCode", "Cannot bind camera provider: ${exc.message}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        val mediaImage = imageProxy.image
        if (mediaImage != null && !handled.get()) {
            val rotation = imageProxy.imageInfo.rotationDegrees
            val image = InputImage.fromMediaImage(mediaImage, rotation)
            val options = BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build()
            val scanner = BarcodeScanning.getClient(options)
            scanner.process(image)
            .addOnSuccessListener { barcodes ->
                val raw = barcodes.firstOrNull()?.rawValue
                val invite = parseScannedInvite(raw)
                if (invite == null) {
                    if (raw != null && unknownCodeLogged.compareAndSet(false, true)) {
                        debugLine("ScanQRCode", "Code read, not a MindTheClub invite: ${describeScannedCode(raw)}")
                    }
                    return@addOnSuccessListener
                }
                if (!handled.compareAndSet(false, true)) return@addOnSuccessListener
                actOnScannedInvite(this, invite)
            }
            .addOnFailureListener { e ->
                debugLine("ScanQRCode", "Cannot scan QR code: ${e.message}")
            }
            .addOnCompleteListener {
                imageProxy.close()
            }
        } else {
            imageProxy.close()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
    }
}