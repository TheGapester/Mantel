package com.family.mantel

import android.service.dreams.DreamService

/** Lets Android show the frame as its screensaver while the tablet charges. */
class FrameDream : DreamService() {
    private lateinit var frame: SlideshowView

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false // a touch goes back to the tablet
        isFullscreen = true
        frame = SlideshowView(this, PhotoLibrary.get(this))
        frame.onNight = { isScreenBright = !it }
        setContentView(frame)
    }

    override fun onDreamingStarted() { super.onDreamingStarted(); frame.start() }
    override fun onDreamingStopped() { frame.stop(); super.onDreamingStopped() }
}
