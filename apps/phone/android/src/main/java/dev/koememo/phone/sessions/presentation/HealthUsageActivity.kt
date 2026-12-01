package dev.koememo.phone.sessions.presentation

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.koememo.phone.R

class HealthUsageActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MaterialAlertDialogBuilder(this).setTitle(R.string.health_title).setMessage(R.string.health_explanation)
            .setPositiveButton(android.R.string.ok, null).setOnDismissListener { finish() }.show()
    }
}
