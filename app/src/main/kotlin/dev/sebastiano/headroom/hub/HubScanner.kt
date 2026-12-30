package dev.sebastiano.headroom.hub

import android.content.Context
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/** Reads a QR code with the camera. */
fun interface HubScanner {
    /** Calls [onText] with what the code says, or [onFailure] when there is no scanner. */
    fun scan(onText: (String) -> Unit, onFailure: () -> Unit)
}

/** The scanner of Google Play services. It has its own screen, so Headroom needs no camera. */
class PlayHubScanner(private val context: Context) : HubScanner {
    override fun scan(onText: (String) -> Unit, onFailure: () -> Unit) {
        val options =
            GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(context, options)
            .startScan()
            .addOnSuccessListener { code -> onText(code.rawValue.orEmpty()) }
            .addOnFailureListener { onFailure() }
    }
}
