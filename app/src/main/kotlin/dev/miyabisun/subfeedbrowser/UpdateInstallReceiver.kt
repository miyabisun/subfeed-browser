package dev.miyabisun.subfeedbrowser

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.widget.Toast

/** Receives PackageInstaller session status callbacks and launches OS confirmation when needed. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != ACTION_INSTALL_RESULT) return
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirm) }.onFailure { err ->
                        Toast
                            .makeText(
                                context,
                                context.getString(R.string.update_failed, err.message ?: err.javaClass.simpleName),
                                Toast.LENGTH_LONG,
                            ).show()
                    }
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                Toast.makeText(context, R.string.update_done, Toast.LENGTH_SHORT).show()
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                Toast.makeText(context, R.string.update_cancelled, Toast.LENGTH_SHORT).show()
            }

            PackageInstaller.STATUS_FAILURE_CONFLICT -> {
                Toast.makeText(context, R.string.update_conflict, Toast.LENGTH_LONG).show()
            }

            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "code=$status"
                Toast.makeText(context, context.getString(R.string.update_failed, msg), Toast.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        const val ACTION_INSTALL_RESULT = "dev.miyabisun.subfeedbrowser.action.INSTALL_RESULT"
    }
}
