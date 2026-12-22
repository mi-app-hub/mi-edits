# Keyframing: possible additions (held for later)

Decided 2026-12-20: release with the keyframing there is now and let feedback decide what comes next. More keyframed
properties add complexity where the editor has just become stable (each one touches the preview, the export, older
projects and the tests, and makes another slider change meaning once keyframes exist).

## What keyframes hold now
- Main clips: zoom, Horizontal, Vertical, Rotate, volume.
- Overlays: position, size, Rotate, opacity; a video over the video's volume too.
- Each keyframe's ease: Smooth, Straight, Hold (Framing › To the Next Keyframe).

## Candidates, most likely asked for first
1. **Volume on sound lanes** (music that ducks and swells at set moments). Cheapest: about half a day, using the clip
   volume path (`Prop.VOLUME`, the preview's `Envelope` gain, the export's `volumeExpr`); sounds have no keyframes yet,
   so `AudioClip` gains `keys` and the timeline draws diamonds on lanes.
2. **Colour over time** (a look or Adjust changing partway through a clip). Expensive: the preview would blend colour
   tables every frame (`TimelineLut`); ffmpeg's `lut3d` can't change over time, so the export would split the clip into
   pieces or blend two graded copies. Only if people ask.
3. **Speed ramps** (a clip slowing down or speeding up smoothly). Hard: changes the clip's length over time, so the
   timeline map, trims, sound (`atempo`) and the preview's player all need a curve, not one speed.
4. **An overlay's crop over time** (a reveal). Medium: the crop expressions in the export, the preview's layout of the
   whole picture per frame.
5. **Text style over time** (colour, size of words, letter spacing). Medium-low value: text is drawn once as a picture
   (`OverlayRender.text`); a changing style means drawing it per frame or crossfading pictures.

## Smaller polish to consider with any of these
- A keyframe's ease shown on its diamond (shape or fill) so it's seen without opening Framing.
- Copying a keyframe's values to another (or all) keyframes.
- Moving keyframes from a panel, for screen readers (now only by dragging the diamond).
