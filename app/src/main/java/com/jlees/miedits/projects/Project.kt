// The saved format of a project: a video, audio or photo edit, made of clips that point at media files (never changing them).
// Change it only by adding (a new field with a default): older versions ignore keys they don't know, so backups and
// saved projects stay readable both ways.
package com.jlees.miedits.projects

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable enum class Kind(val label: String, val icon: String) {
    @SerialName("video") VIDEO("Video", "movie"), @SerialName("audio") AUDIO("Audio", "graphic_eq"), @SerialName("photo") PHOTO("Photo", "photo"),
}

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
    @SerialName("wipe") WIPE("Wipe", "last_page"),
    @SerialName("slide") SLIDE("Slide", "arrow_forward"),
    @SerialName("circle") CIRCLE("Circle", "radio_button_checked"),
    @SerialName("zoom") ZOOM("Zoom", "fullscreen"),
    @SerialName("pixelize") PIXELIZE("Pixelize", "grid_view"),
}

/** What's heard over a transition: the two sounds blended, the first clip's kept to its end, or the next clip's from its start. */
@Serializable enum class TransitionSound(val label: String) {
    @SerialName("blend") BLEND("Blend"), @SerialName("first") FIRST("Keep First"), @SerialName("next") NEXT("Next Right Away"),
}

@Serializable data class Transition(val kind: TransitionKind = TransitionKind.CUT, val ms: Long = 500, val sound: TransitionSound = TransitionSound.BLEND)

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
    /** Warp Audio (Speed): the sound's pitch follows its speed, higher faster and lower slower, as a tape's. */
    val warp: Boolean = false,
    /** Its sound was detached onto an audio lane: the clip itself plays silent. */
    val audioDetached: Boolean = false,
    val hasVideo: Boolean = true,
    val hasAudio: Boolean = true,
    /** The picture as displayed (rotation applied), for fitting it in the frame. */
    val width: Int = 0,
    val height: Int = 0,
    /** The picture's frame rate; Best exports at 60 when a clip was filmed at 50 or more. */
    val fps: Float = 30f,
    /** A photo rather than a video: shown for [outMs] - [inMs] (its [sourceMs] is how long it may be held). */
    val still: Boolean = false,
    /** Its colour and light (Looks and Adjust, shared by photos and video clips). */
    val look: com.jlees.miedits.effects.Look = com.jlees.miedits.effects.Look(),
    /** A photo's crop and turn. */
    val crop: com.jlees.miedits.effects.Crop = com.jlees.miedits.effects.Crop(),
    /** A photo's masked adjustments, applied in order. */
    val masks: List<com.jlees.miedits.effects.Mask> = emptyList(),
    /** Where it sits in the frame (two fingers on the preview, or Crop's Border for a photo): zoomed, moved, turned. */
    val place: Placement = Placement(),
    /** Its framing over time (Keyframes.kt): when there are any, they say where it is, [place] only what they don't. */
    val keys: List<Keyframe> = emptyList(),
    /** Its framing's last keyframe runs smoothly on into the next clip's first, across their cut or transition, as one
     *  curve (Keyframes.kt's framingKeys); both need keyframes. */
    val linkNext: Boolean = false,
    /** Its sound's effects (EQ, compressor, noise reduction…), shared with the audio editor. */
    val fx: com.jlees.miedits.effects.SoundFx = com.jlees.miedits.effects.SoundFx(),
    /**
     * A photo's picture made from it by Erase or Enhance (photo/Retouch.kt: a file in files/media/), drawn in its place;
     * [uri] stays the original, never changed, so Undo goes back to it.
     */
    val base: String? = null,
) {
    /** Anything changed about how it looks (the photo renderer or a colour table needed). */
    val styled get() = !look.isNone || !crop.isNone || masks.any { it.on } || base != null
    /** The picture a photo is drawn from: Erase's or Enhance's, else the photo itself. */
    val picture get() = base ?: uri
}

/** How long a photo can be held on a timeline (its "file length"), and how long it's put there for. */
const val STILL_MAX_MS = 3_600_000L
const val STILL_DEFAULT_MS = 3_000L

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
    /** Warp Audio, as a clip's: its pitch follows its speed. */
    val warp: Boolean = false,
    /** Its effects (EQ, compressor, noise reduction…), shared with the audio editor. */
    val fx: com.jlees.miedits.effects.SoundFx = com.jlees.miedits.effects.SoundFx(),
    /** It dips while the main track's sound (speech) plays: music under a voice. */
    val duck: Boolean = false,
)

/** What fills a video's frame around a clip of another shape. */
@Serializable enum class BackdropKind(val label: String) {
    @SerialName("black") BLACK("Black"), @SerialName("blur") BLUR("Blur"), @SerialName("color") COLOR("Color"),
}
/**
 * A clip moved within its frame: [scale] times its fitted size (under 1 shows the background round it), its middle
 * [x], [y] off the frame's (shares of the frame's width and height, down positive), turned [rotation] degrees
 * clockwise. The frame keeps its shape whatever this is.
 */
@Serializable data class Placement(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f, val rotation: Float = 0f) {
    val isNone get() = this == Placement()

    /** This moved by a two-finger gesture: [zoom] times bigger, [dx], [dy] further (shares of the frame), [turn] degrees more. */
    fun moved(zoom: Float, dx: Float, dy: Float, turn: Float): Placement {
        val z = (scale * zoom).coerceIn(0.2f, 8f)
        // (as far as half the picture each way and a half frame more, however big it's zoomed: a fixed 1.5 frames kept a
        // picture zoomed far in from ever reaching its edges, the user, 2026-12-17)
        val reach = maxOf(1.5f, 0.5f + z / 2)
        return Placement(z, (x + dx).coerceIn(-reach, reach), (y + dy).coerceIn(-reach, reach), rotation + turn)
    }

    /**
     * Settled on whole quarter turns, its own size and the middle when near them (within 4°, 5%, 2.5% of the frame: a
     * pull you feel, a tick each time it lands), applied to what's kept, never to the gesture's own running value: a
     * slow turn could never leave 0. Any number of turns (the user, 2026-12-20: clips spin between keyframes as
     * overlays do; kept to -180..180, a turn on past 180 was stored as -170 and a keyframe went the long way round). Pure.
     */
    fun snapped(): Placement {
        val quarter = Math.round(rotation / 90f) * 90f
        return Placement(
            scale = if (kotlin.math.abs(scale - 1f) < 0.05f) 1f else scale,
            x = if (kotlin.math.abs(x) < 0.025f) 0f else x,
            y = if (kotlin.math.abs(y) < 0.025f) 0f else y,
            rotation = if (kotlin.math.abs(rotation - quarter) < 4f) quarter else rotation,
        )
    }

    /** Which of its places it's settled on (a quarter turn, its own size, the middle across, the middle down): a tick when one's reached. */
    val settled get() = listOf(rotation % 90f == 0f, scale == 1f, x == 0f, y == 0f)
}

@Serializable data class Backdrop(val kind: BackdropKind = BackdropKind.BLACK, /** ARGB, for [BackdropKind.COLOR]. */ val color: Long = 0xFFFFFFFF)

/** A folder of projects on the home page, as mi. Notes' are of notes. */
@Serializable data class Folder(val id: String, val name: String)

@Serializable data class Project(
    val id: String,
    val name: String,
    val kind: Kind,
    val aspect: Aspect = Aspect.PORTRAIT,
    val clips: List<Clip> = emptyList(),
    val audio: List<AudioClip> = emptyList(),
    /** Audio projects: even out the loudness on export. */
    val normalize: Boolean = false,
    /** Effects on the whole sound (an audio project's master), after each clip's own. */
    val fx: com.jlees.miedits.effects.SoundFx = com.jlees.miedits.effects.SoundFx(),
    /** A video's text, stickers, pictures-in-picture and captions, over its picture (Overlays.kt). */
    val overlays: List<Overlay> = emptyList(),
    /** Around a clip of another shape than the video's. */
    val backdrop: Backdrop = Backdrop(),
    /** The video's start and end: its first clip coming in from black, its last going to black (Timeline.kt's edgeIn). */
    val opening: Transition = Transition(),
    val closing: Transition = Transition(),
    /** Made from a Gallery photo or video (edited in place): when that was taken (ms), for dating its export. */
    val originalTakenAt: Long? = null,
    /** The folder it's in ([Folder.id]), or none: shown under All Projects either way (the user, 2026-12-21). */
    val folder: String? = null,
    val createdAt: Long,
    val editedAt: Long = createdAt,
    /** In Recently Deleted since then (ms); null while it's a project you have. */
    val deletedAt: Long? = null,
)
