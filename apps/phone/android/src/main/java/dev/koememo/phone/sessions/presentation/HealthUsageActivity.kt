package dev.koememo.phone.sessions.presentation

import android.os.Bundle
import dev.koememo.phone.presentation.PhoneActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.koememo.phone.R

class HealthUsageActivity : PhoneActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MaterialAlertDialogBuilder(this).setTitle(R.string.health_title).setMessage(R.string.health_explanation)
            .setPositiveButton(android.R.string.ok, null).setOnDismissListener { finish() }.show()
    }
}
