package dev.koememo.phone.presentation

import android.content.Context
import android.content.ContextWrapper
import androidx.core.content.edit
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import com.google.android.material.bottomsheet.BottomSheetDialog
import dev.koememo.phone.R
import dev.koememo.phone.platform.PhonePlatform

internal enum class Skin { AUTO, KOE, COLOR }
internal enum class Tone(val mode: Int) {
    AUTO(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
    LIGHT(AppCompatDelegate.MODE_NIGHT_NO),
    DARK(AppCompatDelegate.MODE_NIGHT_YES)
}

internal data class PhoneAppearance(
    val skin: Skin = Skin.AUTO, val tone: Tone = Tone.AUTO,
    val blur: Boolean = true, val accent: Boolean = false,
    val haptics: Boolean = true, val reduced: Boolean = false
) {
    fun useColor(platform: PhonePlatform) = skin == Skin.COLOR || skin == Skin.AUTO && platform.colorFamily

    fun save(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit {
            putString("skin", skin.name)
            putString("tone", tone.name)
            putBoolean("blur", blur)
            putBoolean("accent", accent)
            putBoolean("haptics", haptics)
            putBoolean("reduced", reduced)
        }
    }

    companion object {
        private const val FILE = "phone-appearance"
        fun read(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).let { p ->
            PhoneAppearance(Skin.entries.find { it.name == p.getString("skin", null) } ?: Skin.AUTO,
                Tone.entries.find { it.name == p.getString("tone", null) } ?: Tone.AUTO,
                p.getBoolean("blur", true), p.getBoolean("accent", false),
                p.getBoolean("haptics", true), p.getBoolean("reduced", false))
        }
    }
}

abstract class PhoneActivity : AppCompatActivity() {
    internal val appearance by lazy { PhoneAppearance.read(this) }
    override fun onCreate(savedInstanceState: Bundle?) {
        delegate.localNightMode = appearance.tone.mode
        if (appearance.useColor(PhonePlatform.current)) setTheme(R.style.PhoneTheme_Color)
        super.onCreate(savedInstanceState)
        if (appearance.accent && Build.VERSION.SDK_INT >= 31) theme.applyStyle(R.style.SystemAccent, true)
    }
}

internal val Context.look: PhoneAppearance
    get() {
        // Material wraps the Activity. Avoid reading preferences from the animation frame loop.
        var owner = this
        while (owner is ContextWrapper) {
            if (owner is PhoneActivity) return owner.appearance
            owner = owner.baseContext ?: break
        }
        return PhoneAppearance.read(this)
    }
internal val Context.colorStyle get() = look.useColor(PhonePlatform.current)
internal fun View.selectionFeedback() {
    if (context.look.haptics) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
}

internal fun BottomSheetDialog.styleSheet(owner: Context) {
    val prefs = owner.look
    val panel = window ?: return
    if (prefs.reduced) panel.setWindowAnimations(R.style.LiveSheetNoMotion)
    if (Build.VERSION.SDK_INT >= 31 && prefs.blur && owner.colorStyle &&
        owner.getSystemService(WindowManager::class.java).isCrossWindowBlurEnabled) {
        panel.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        panel.attributes = panel.attributes.apply {
            blurBehindRadius = panel.decorView.dp(20)
            dimAmount = 0.24f
        }
    }
}
