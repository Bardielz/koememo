package dev.koememo.phone

import dev.koememo.phone.platform.PhonePlatform
import dev.koememo.phone.presentation.PhoneAppearance
import dev.koememo.phone.presentation.Skin
import org.junit.Assert.*
import org.junit.Test

class PhoneAppearanceTest {
    @Test fun automaticKeepsUnknownDevicesOnKoeMemo() {
        val prefs = PhoneAppearance()
        for (brand in listOf("Samsung", "Google", "Xiaomi", "")) {
            assertFalse(prefs.useColor(PhonePlatform(brand, 37)))
        }
        for (brand in listOf("oppo", "OnePlus", " REALME ")) {
            assertTrue(prefs.useColor(PhonePlatform(brand, 37)))
        }
    }

    @Test fun manualSelectionNeverChangesLiveNotificationRouting() {
        val generic = PhonePlatform("Google", 37)
        val oneplus = PhonePlatform("OnePlus", 37)
        assertTrue(PhoneAppearance(Skin.COLOR).useColor(generic))
        assertFalse(generic.titleCaptions)
        assertFalse(PhoneAppearance(Skin.KOE).useColor(oneplus))
        assertTrue(oneplus.titleCaptions)
        assertFalse(oneplus.copy(sdk = 35).titleCaptions)
    }
}
