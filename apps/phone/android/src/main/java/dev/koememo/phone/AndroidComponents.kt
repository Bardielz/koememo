package dev.koememo.phone

import dev.koememo.phone.recording.infrastructure.PhoneCaptureService
import dev.koememo.phone.sessions.presentation.RecordingLibraryActivity
import dev.koememo.phone.speakers.presentation.SpeakerLabelsActivity
import dev.koememo.phone.sync.infrastructure.RecordingSyncService
import dev.koememo.phone.transcription.infrastructure.offline.OfflineTranscriptionJob
import dev.koememo.phone.transcription.presentation.TranscriptActivity
import dev.koememo.phone.transcription.presentation.TranscriptToolsActivity

/** Stable component identities for Android, saved notifications and persisted jobs. */
class LibraryActivity : RecordingLibraryActivity()
class TranscriptionActivity : TranscriptActivity()
class TranscriptLabActivity : TranscriptToolsActivity()
class SpeakerActivity : SpeakerLabelsActivity()
class PhoneRecordingService : PhoneCaptureService()
class SyncService : RecordingSyncService()
class TranscriptionJob : OfflineTranscriptionJob()
