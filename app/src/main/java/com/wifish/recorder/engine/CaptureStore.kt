package com.wifish.recorder.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Base64

/** One captured password submission, exactly as entered by the client. */
data class CaptureEntry(
    val id: Long,
    val timestampMs: Long,
    val password: String,
    val ipAddress: String,
    val userAgent: String,
    val deviceInfo: String
)

/**
 * Persistent capture log backed by a plain file (one entry per line, fields
 * Base64-encoded so passwords containing any characters survive intact).
 * [entries] is newest-first and updates synchronously inside [add], so the UI
 * shows a password the instant it is submitted.
 *
 * The encode/parse format is pure JVM logic and unit-tested directly.
 */
class CaptureStore(private val file: File) {

    private val lock = Any()
    private val _entries = MutableStateFlow<List<CaptureEntry>>(loadFromDisk())
    val entries: StateFlow<List<CaptureEntry>> = _entries.asStateFlow()

    fun add(password: String, ipAddress: String, userAgent: String): CaptureEntry {
        val entry = CaptureEntry(
            id = System.nanoTime(),
            timestampMs = System.currentTimeMillis(),
            password = password,
            ipAddress = ipAddress,
            userAgent = userAgent,
            deviceInfo = DeviceInfo.describe(userAgent)
        )
        synchronized(lock) {
            _entries.value = listOf(entry) + _entries.value
            persistLocked()
        }
        return entry
    }

    fun delete(id: Long) {
        synchronized(lock) {
            _entries.value = _entries.value.filter { it.id != id }
            persistLocked()
        }
    }

    fun clear() {
        synchronized(lock) {
            _entries.value = emptyList()
            persistLocked()
        }
    }

    private fun loadFromDisk(): List<CaptureEntry> {
        return try {
            if (!file.exists()) emptyList() else parse(file.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun persistLocked() {
        try {
            file.parentFile?.mkdirs()
            file.writeText(serialize(_entries.value), Charsets.UTF_8)
        } catch (_: Exception) {
            // In-memory list remains authoritative for this session.
        }
    }

    companion object {
        private fun encode(value: String): String =
            Base64.getEncoder().encodeToString(value.toByteArray(Charsets.UTF_8))

        private fun decode(value: String): String = try {
            String(Base64.getDecoder().decode(value), Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }

        /** Serializes entries (expected newest-first) as `id|ts|pw|ip|ua|device` Base64 lines. */
        fun serialize(entries: List<CaptureEntry>): String =
            entries.joinToString("\n") { e ->
                listOf(
                    e.id.toString(),
                    e.timestampMs.toString(),
                    encode(e.password),
                    encode(e.ipAddress),
                    encode(e.userAgent),
                    encode(e.deviceInfo)
                ).joinToString("|")
            }

        fun parse(text: String): List<CaptureEntry> {
            if (text.isBlank()) return emptyList()
            return text.lineSequence().mapNotNull { line ->
                val parts = line.split("|")
                if (parts.size != 6) return@mapNotNull null
                val id = parts[0].toLongOrNull() ?: return@mapNotNull null
                val ts = parts[1].toLongOrNull() ?: return@mapNotNull null
                CaptureEntry(
                    id = id,
                    timestampMs = ts,
                    password = decode(parts[2]),
                    ipAddress = decode(parts[3]),
                    userAgent = decode(parts[4]),
                    deviceInfo = decode(parts[5])
                )
            }.toList()
        }
    }
}
