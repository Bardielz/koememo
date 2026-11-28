package dev.koememo.phone.sessions.domain

import java.io.File

internal const val PHONE_SOURCE = "phone-local"

internal fun File.isPhoneSession() = parentFile?.name == PHONE_SOURCE
