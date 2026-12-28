package com.blutheist.music.audio

/** Transition maths (lib/audio.ts `fadeMsForNext`, `planBlend`): pure, run once per song, so plain Kotlin. */
object Blend {
    /**
     * Automix owns transitions, so it works out of the box: no crossfade duration set means a sensible 6 s blend rather than
     * no transition at all.
     */
    fun fadeMs(smartFade: Boolean, crossfadeSeconds: Double): Int {
        val fallback = if (smartFade) 6.0 else 0.0
        val sec = if (crossfadeSeconds != 0.0 && !crossfadeSeconds.isNaN()) crossfadeSeconds else fallback
        return Math.max(0.0, Math.floor(sec * 1000 + 0.5)).toInt()
    }

    data class Plan(val outAt: Double, val inAt: Double)

    /**
     * Where a blend starts on the outgoing song ([Plan.outAt]) and where the incoming one joins ([Plan.inAt]), in each song's own
     * media seconds. With [edges] the blend ends where the outgoing song's sound ends and the incoming song enters at its first
     * sound. With [beats] (Automix) the start slides earlier by under one beat so the incoming song's beat lands on an outgoing
     * beat: the beat nearest the blend's middle when the tempos are within 4%, else its first sound.
     */
    fun plan(out: TrackAnalysis?, outDuration: Double, inc: TrackAnalysis?, blendSec: Double, edges: Boolean, beats: Boolean): Plan {
        val inAt = if (edges) (inc?.head ?: 0.0) else 0.0
        var outAt = outDuration - (if (edges) (out?.tail ?: 0.0) else 0.0) - blendSec
        val outro = if (beats) out?.outro else null
        val intro = if (beats) inc?.intro else null
        if (outro != null && outro.bpm > 0) {
            val beat = 60 / outro.bpm
            var lands = inAt
            if (intro != null && intro.bpm > 0 && Math.abs(intro.bpm - outro.bpm) / outro.bpm <= 0.04) {
                val ib = 60 / intro.bpm
                lands = intro.at + Math.max(0.0, Math.floor((inAt + blendSec / 2 - intro.at) / ib + 0.5)) * ib
            }
            // Where the outgoing song is when the incoming one reaches `lands`, off its beat grid by `slip`.
            val slip = (((outAt + lands - inAt - outro.at) % beat) + beat) % beat
            outAt -= slip
        }
        return Plan(Math.max(0.0, outAt), inAt)
    }
}
