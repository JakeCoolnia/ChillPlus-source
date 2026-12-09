package com.chillplus.app.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import java.io.File

sealed interface InstallResult {
    /** Android is showing its "Update this app?" confirmation. */
    data object WaitingForUser : InstallResult
    data object Success : InstallResult
    data class Failed(val message: String) : InstallResult
}

/**
 * Hands a downloaded APK to Android's package installer. Android itself refuses the update
 * unless it's signed with the same key as the installed app, and asks the user to confirm
 * (on Android 12+ later updates may go through without asking).
 */
object UpdateInstaller {
    private val _results = MutableSharedFlow<InstallResult>(extraBufferCapacity = 8)
    val results: SharedFlow<InstallResult> = _results.asSharedFlow()

    internal fun report(result: InstallResult) {
        Log.i(TAG, "install result: $result")
        _results.tryEmit(result)
    }

    /** Whether the user has allowed Chill+ to install apps ("install unknown apps"). */
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    suspend fun install(context: Context, apk: File) = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("base.apk", 0, apk.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val intent = Intent(context, InstallResultReceiver::class.java).setPackage(context.packageName)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(context, id, intent, flags)
            Log.i(TAG, "committing install session $id (${apk.length()} bytes)")
            session.commit(pending.intentSender)
        }
    }

    const val TAG = "ChillPlusUpdate"
}

/** Receives the package installer's progress for an update session. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Int.MIN_VALUE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(confirm)
                    UpdateInstaller.report(InstallResult.WaitingForUser)
                } else {
                    UpdateInstaller.report(InstallResult.Failed("Android didn't show the install prompt"))
                }
            }
            PackageInstaller.STATUS_SUCCESS -> UpdateInstaller.report(InstallResult.Success)
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateInstaller.report(InstallResult.Failed("Update cancelled"))
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                UpdateInstaller.report(InstallResult.Failed(msg ?: "Install failed (status $status)"))
            }
        }
    }
}
