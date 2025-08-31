package com.anofax.handsfree

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.appcompat.app.AlertDialog
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

object PermissionsHelper {

    private const val TAG = "PermissionsHelper"
    const val ALL_PERMISSIONS_REQUEST_CODE = 101

    val REQUIRED_PERMISSIONS = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.FOREGROUND_SERVICE_MICROPHONE,
            Manifest.permission.FOREGROUND_SERVICE_LOCATION
        )
    } else {
        arrayOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_FINE_LOCATION
        )
    }

    fun checkAndRequestAllPermissions(activity: Activity) {
        val permissionsToRequest = REQUIRED_PERMISSIONS.filter {
            ContextCompat.checkSelfPermission(activity, it) != PackageManager.PERMISSION_GRANTED
        }

        if (permissionsToRequest.isNotEmpty()) {
            ActivityCompat.requestPermissions(
                activity,
                permissionsToRequest.toTypedArray(),
                ALL_PERMISSIONS_REQUEST_CODE
            )
        } else {
            Log.d(TAG, "All required permissions already granted.")
        }
    }

    fun handlePermissionsResult(
        activity: Activity,
        requestCode: Int,
        grantResults: IntArray
    ) {
        if (requestCode == ALL_PERMISSIONS_REQUEST_CODE) {
            val allPermissionsGranted = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            if (allPermissionsGranted) {
                Log.d(TAG, "All required permissions granted by user.")
            } else {
                Log.w(TAG, "A permission was denied by user.")
                showPermissionsRequiredDialog(activity)
            }
        }
    }

    private fun showPermissionsRequiredDialog(activity: Activity) {
        AlertDialog.Builder(activity)
            .setTitle("Permissions Required")
            .setMessage("This app requires Audio, Location, and Notification permissions to function. Please grant all permissions to continue.")
            .setCancelable(false)
            .setPositiveButton("Grant") { _, _ ->
                checkAndRequestAllPermissions(activity)
            }
            .setNegativeButton("Exit") { _, _ ->
                activity.finish()
            }
            .show()
    }
}