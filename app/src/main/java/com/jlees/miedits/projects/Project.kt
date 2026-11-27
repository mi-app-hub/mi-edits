// The saved format of a project: a video or audio edit, made of clips that point at media files (never changing them).
// Change it only by adding (a new field with a default): older versions ignore keys they don't know, so backups and
// saved projects stay readable both ways.
package com.jlees.miedits.projects

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable enum class Kind { @SerialName("video") VIDEO, @SerialName("audio") AUDIO }

/** A video project's shape. [w]:[h] is the ratio; Original takes the first clip's own. */
@Serializable enum class Aspect(val label: String, val w: Int, val h: Int) {
    @SerialName("9:16") PORTRAIT("9:16", 9, 16),
    @SerialName("1:1") SQUARE("1:1", 1, 1),
    @SerialName("4:5") FOUR_FIVE("4:5", 4, 5),
    @SerialName("16:9") LANDSCAPE("16:9", 16, 9),
    @SerialName("original") ORIGINAL("Original", 0, 0),
}

/** How one clip turns into the next. [CUT] is none. */
@Serializable enum class TransitionKind(val label: String, val icon: String) {
    @SerialName("cut") CUT("None", "block"),
    @SerialName("fade") FADE("Fade", "contrast"),
    @SerialName("dissolve") DISSOLVE("Dissolve", "swap_horiz"),
    @SerialName("fade_black") FADE_BLACK("Fade to Black", "brightness_6"),
    @SerialName("fade_white") FADE_WHITE("Fade to White", "brightness_6"),
}

@Serializable data class Transition(val kind: TransitionKind = TransitionKind.CUT, val ms: Long = 500)

/** A clip's colour sliders, each -1..1 with 0 unchanged. */
@Serializable data class Adjust(
    val brightness: Float = 0f, val contrast: Float = 0f, val saturation: Float = 0f, val warmth: Float = 0f, val tint: Float = 0f,
) { val isNone get() = this == Adjust() }

/**
 * One piece of a media file on the main track: [inMs]..[outMs] of the file (whose whole length is [sourceMs]), played
 * at [speed]. Audio projects use clips too, with no picture.
 */
@Serializable data class Clip(
    val id: String,
    /** content:// (a file you picked; mi. Edits keeps permission to read it) or file:// (a recording, or a copy). */
    val uri: String,
    val name: String,
    val sourceMs: Long,
    val inMs: Long = 0,
    val outMs: Long = sourceMs,
    val speed: Float = 1f,
    /** 0..2, 1 as recorded. */
    val volume: Float = 1f,
    val adjust: Adjust = Adjust(),
    /** Into the next clip. */
    val transition: Transition = Transition(),
    val fadeInMs: Long = 0,
    val fadeOutMs: Long = 0,
    /** Pitch shift in semitones (-12..12), apart from speed (which keeps the pitch). */
    val pitch: Int = 0,
    /** Its sound was detached onto an audio lane: the clip itself plays silent. */
    val audioDetached: Boolean = false,
    val hasVideo: Boolean = true,
    val hasAudio: Boolean = true,
    /** The picture as displayed (rotation applied), for fitting it in the frame. */
    val width: Int = 0,
    val height: Int = 0,
    /** The picture's frame rate; Best exports at 60 when a clip was filmed at 50 or more. */
    val fps: Float = 30f,
)

/** What a sound on an audio lane is: lanes hold one kind each, so detached sound never crowds the music. */
@Serializable enum class AudioKind(val label: String, val icon: String) {
    @SerialName("music") MUSIC("Music", "music_note"),
    @SerialName("voice") VOICE("Voiceover", "mic"),
    @SerialName("detached") DETACHED("Clip Audio", "graphic_eq"),
}

/** A sound under the video, on audio lane [lane], starting at [startMs] of the timeline. */
@Serializable data class AudioClip(
    val id: String,
    val uri: String,
    val name: String,
    val kind: AudioKind,
    val lane: Int,
    val startMs: Long,
    val sourceMs: Long,
    val inMs: Long = 0,
    val outMs: Long = sourceMs,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val fadeInMs: Long = 0,
    val fadeOutMs: Long = 0,
    /** Pitch shift in semitones (-12..12), apart from speed: a detached clip's sound keeps its clip's. */
    val pitch: Int = 0,
)

@Serializable data class Project(
    val id: String,
    val name: String,
    val kind: Kind,
    val aspect: Aspect = Aspect.PORTRAIT,
    val clips: List<Clip> = emptyList(),
    val audio: List<AudioClip> = emptyList(),
    /** Audio projects: even out the loudness on export. */
    val normalize: Boolean = false,
    val createdAt: Long,
    val editedAt: Long = createdAt,
    /** In Recently Deleted since then (ms); null while it's a project you have. */
    val deletedAt: Long? = null,
)
