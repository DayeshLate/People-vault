package com.example.data.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.BuildConfig
import java.io.File
import java.util.UUID

object CameraCaptureHelper {

    fun hasCameraApp(context: Context): Boolean {
        val intent = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
        return intent.resolveActivity(context.packageManager) != null
    }

    fun createTempCaptureUri(context: Context, prefix: String = "cam"): Uri {
        val dir = File(context.cacheDir, "camera_captures").apply { mkdirs() }
        val safePrefix = MediaStorageManager.sanitizeSegment(prefix)
        val outFile = File(dir, "${safePrefix}_${UUID.randomUUID().toString().take(8)}.jpg")
        return FileProvider.getUriForFile(
            context,
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            outFile,
        )
    }
}
