package com.phoneconnect.tv

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import java.net.URL
import kotlin.concurrent.thread

/** TV app updates itself from the phone (no Downloader needed after this version). */
object SelfUpdate {
    fun install(ctx: Context, url: String, onError: (String) -> Unit) {
        val app = ctx.applicationContext
        thread(name = "pctv-update") {
            try {
                val pi = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                val id = pi.createSession(params)
                pi.openSession(id).use { session ->
                    URL(url).openStream().use { input ->
                        session.openWrite("PhoneConnectToTV.apk", 0, -1).use { out ->
                            input.copyTo(out, 64 * 1024)
                            session.fsync(out)
                        }
                    }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val pending = PendingIntent.getBroadcast(app, 0, Intent(app, InstallResultReceiver::class.java), flags)
                    session.commit(pending.intentSender)
                }
            } catch (e: Exception) {
                onError("Mise à jour impossible : gardez Phone Connect ouvert sur le téléphone et réessayez.")
            }
        }
    }
}

class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999) == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { context.startActivity(confirm) } catch (_: Exception) { }
        }
    }
}
