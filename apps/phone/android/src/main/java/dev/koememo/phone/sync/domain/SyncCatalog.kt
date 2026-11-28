package dev.koememo.phone.sync.domain

/** Last fully received watch manifest, published before any segment downloads begin. */
internal data class SyncCatalog(val observedMs: Long, val hashes: Map<String, String>)
