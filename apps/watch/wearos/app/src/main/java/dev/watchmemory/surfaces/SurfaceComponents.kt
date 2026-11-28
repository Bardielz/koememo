package dev.watchmemory.surfaces

import dev.watchmemory.recording.presentation.surfaces.RecorderComplicationService
import dev.watchmemory.recording.presentation.surfaces.RecorderTileService

/** Wear OS persists the component names of pinned tiles and watch-face complications. */
class RecordingTile : RecorderTileService()
class RecordingComplication : RecorderComplicationService()
