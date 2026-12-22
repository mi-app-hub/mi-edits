#!/bin/sh
# Builds the ffmpeg command-line tool for 64-bit Android phones (arm64-v8a) and puts it where the app ships it:
# app/src/main/jniLibs/arm64-v8a/libffmpeg.so. Android only unpacks (and lets apps run) files in that folder named
# lib*.so, so the program goes by a library's name; the app runs it as a separate process (media/Ffmpeg.kt).
#
# LGPL only (no --enable-gpl, no x264/x265, none of ffmpeg's GPL filters such as eq), so mi. Edits stays MIT. Video is encoded by the phone's own hardware
# encoders (MediaCodec, through Android's NDK); MP3 by LAME (LGPL); WebM's VP8 by libvpx (BSD): the phone's own VP8
# encoder hung at 0% on a Pixel (the user, 2026-12-19), whichever was named. No network code: FFmpeg only ever reads and writes
# local files. --enable-jni is only what configure asks for before MediaCodec: run as its own process there's no Java
# VM, and FFmpeg talks to MediaCodec through the NDK (AMediaCodec) instead.
# Only what mi. Edits uses is built in (the lists below): reading the usual phone, camera and web formats, the encoders
# and containers of each export format, and the filters ExportPlan.kt writes. A new export feature that needs another
# filter or format adds it to these lists (the export then fails with "No such filter" or "Unknown encoder" until it's
# here). Decoding is FFmpeg's own, on the CPU: a Pixel's own HEVC decoder, through the NDK, started on a 10-bit HDR clip
# and never gave a frame (every export sat at 0%, 2026-12-15). Don't add the MediaCodec decoders back.
#
# Linked for 16 KB memory pages (-z max-page-size=16384), which newer phones use: a 4 KB-aligned binary is flagged as
# not 16 KB compatible.
#
# Usage: ffmpeg/build.sh   (needs the Android NDK; sources are downloaded into ffmpeg/build/, which git ignores)
set -e
cd "$(dirname "$0")"
FFMPEG=7.1.2
LAME=3.100
VPX=1.15.2
API=26
NDK=${ANDROID_NDK:-$HOME/Library/Android/sdk/ndk/27.1.12297006}
TC=$NDK/toolchains/llvm/prebuilt/darwin-x86_64
CC=$TC/bin/aarch64-linux-android$API-clang
WORK=$PWD/build
PREFIX=$WORK/prefix
OUT=$PWD/../app/src/main/jniLibs/arm64-v8a
JOBS=$(sysctl -n hw.ncpu 2>/dev/null || nproc)

DECODERS=h264,hevc,vp8,vp9,mpeg4,h263,mpeg1video,mpeg2video,mjpeg,prores,gif,png,apng,bmp,tiff,webp,aac,aac_latm,mp3,mp3float,mp2,flac,opus,vorbis,alac,ac3,eac3,amrnb,amrwb,wmav1,wmav2,wavpack,ape,tta,adpcm_ima_wav,adpcm_ms,pcm_s16le,pcm_s16be,pcm_s24le,pcm_s24be,pcm_s32le,pcm_f32le,pcm_u8,pcm_mulaw,pcm_alaw
ENCODERS=h264_mediacodec,hevc_mediacodec,vp8_mediacodec,vp9_mediacodec,libvpx_vp8,aac,libmp3lame,flac,opus,vorbis,alac,ac3,pcm_s16le,pcm_s16be,pcm_s24le,gif,apng,png,mjpeg,bmp,tiff,mpeg4
DEMUXERS=mov,matroska,mp3,aac,wav,flac,ogg,avi,mpegts,mpegps,amr,asf,flv,gif,aiff,caf,wv,ape,tta,ac3,image2,png_pipe,jpeg_pipe,bmp_pipe,tiff_pipe,webp_pipe,gif_pipe,concat
# muxers: each export and conversion format's container, image2 (still frames, photos), null (checks), and pcm_s16le:
# raw samples for the waveforms (media/Waveform.kt)
MUXERS=mp4,mov,ipod,3gp,matroska,webm,avi,mpegts,gif,apng,image2,mp3,adts,ac3,wav,aiff,flac,ogg,opus,caf,null,pcm_s16le
PARSERS=h264,hevc,vp8,vp9,mpeg4video,mpegvideo,mjpeg,png,bmp,webp,aac,aac_latm,mpegaudio,flac,opus,vorbis,ac3
BSFS=extract_extradata,h264_mp4toannexb,hevc_mp4toannexb,aac_adtstoasc,vp9_superframe,h264_metadata,hevc_metadata,null
FILTERS=setpts,asetpts,fps,scale,pad,setsar,setdar,format,aformat,lutyuv,hue,colorchannelmixer,color,anullsrc,trim,atrim,aresample,asetrate,atempo,volume,afade,concat,xfade,acrossfade,adelay,amix,loudnorm,tpad,split,asplit,palettegen,paletteuse,null,anull,nullsink,anullsink,transpose,hflip,vflip,rotate,sine,testsrc2,smptebars,lut3d,curves,vignette,noise,unsharp,gblur,avgblur,crop,overlay,colorkey,chromakey,despill,alphamerge,alphaextract,fade,loop,reverse,areverse,select,tile,showwavespic,showspectrumpic,zoompan,drawbox,equalizer,superequalizer,bass,treble,highpass,lowpass,acompressor,agate,afftdn,anlmdn,aecho,chorus,flanger,aphaser,tremolo,vibrato,stereowiden,extrastereo,pan,amerge,alimiter,dynaudnorm,sidechaincompress,silenceremove,apad,aloop,blend,aeval,setparams

mkdir -p "$WORK/src" "$PREFIX" "$OUT"
cd "$WORK/src"
[ -d ffmpeg-$FFMPEG ] || { curl -sL https://ffmpeg.org/releases/ffmpeg-$FFMPEG.tar.xz | tar xJ; }
[ -d libvpx-$VPX ] || { curl -sL https://github.com/webmproject/libvpx/archive/refs/tags/v$VPX.tar.gz | tar xz; }
[ -d lame-$LAME ] || { curl -sL https://downloads.sourceforge.net/project/lame/lame/$LAME/lame-$LAME.tar.gz | tar xz; }

# ---- LAME (MP3 encoding), a static library
if [ ! -f "$PREFIX/lib/libmp3lame.a" ]; then
  cd lame-$LAME
  ./configure --host=aarch64-linux-android --prefix="$PREFIX" --disable-shared --enable-static --disable-frontend \
    --disable-decoder CC="$CC" AR="$TC/bin/llvm-ar" RANLIB="$TC/bin/llvm-ranlib" CFLAGS="-O2 -fPIC" >/dev/null
  make -j"$JOBS" >/dev/null && make install >/dev/null
  cd ..
fi

# ---- libvpx (WebM's VP8 encoding only), a static library
if [ ! -f "$PREFIX/lib/libvpx.a" ]; then
  cd libvpx-$VPX
  CC="$CC" CXX="$CC++" AR="$TC/bin/llvm-ar" AS="$CC" LD="$CC" STRIP="$TC/bin/llvm-strip" NM="$TC/bin/llvm-nm" \
    ./configure --target=arm64-android-gcc --prefix="$PREFIX" --disable-shared --enable-static --enable-pic \
    --disable-examples --disable-tools --disable-docs --disable-unit-tests --disable-vp9 --disable-vp8-decoder \
    --enable-vp8-encoder --enable-realtime-only --disable-webm-io --disable-libyuv >/dev/null
  make -j"$JOBS" >/dev/null && make install >/dev/null
  cd ..
fi

# ---- FFmpeg: the ffmpeg tool, statically linked against its own libraries, with mi. Edits' fixes (../../patches)
cd ffmpeg-$FFMPEG
# (only this build's own libraries: never the Mac's, through Homebrew's pkg-config)
export PKG_CONFIG_LIBDIR="$PREFIX/lib/pkgconfig" PKG_CONFIG_PATH=
for p in "$WORK"/../patches/*.patch; do patch -p1 -N -s --dry-run < "$p" >/dev/null 2>&1 && patch -p1 -N -s < "$p"; done
./configure \
  --target-os=android --arch=aarch64 --cpu=armv8-a --enable-cross-compile \
  --cc="$CC" --cxx="$CC++" --nm="$TC/bin/llvm-nm" --ar="$TC/bin/llvm-ar" --ranlib="$TC/bin/llvm-ranlib" \
  --strip="$TC/bin/llvm-strip" --sysroot="$TC/sysroot" --prefix="$PREFIX" \
  --disable-shared --enable-static --enable-pic \
  --disable-doc --disable-debug --disable-ffplay --disable-ffprobe \
  --disable-network --disable-avdevice --disable-indevs --disable-outdevs \
  --disable-everything --enable-protocol=file,pipe \
  --enable-decoder=$DECODERS --enable-encoder=$ENCODERS --enable-demuxer=$DEMUXERS --enable-muxer=$MUXERS \
  --enable-parser=$PARSERS --enable-bsf=$BSFS --enable-filter=$FILTERS \
  --enable-jni --enable-mediacodec --enable-libmp3lame --enable-libvpx \
  --extra-cflags="-I$PREFIX/include -O2" --extra-ldflags="-L$PREFIX/lib -Wl,-z,max-page-size=16384" --extra-libs="-lmediandk -landroid -lm" \
  >/dev/null
make -j"$JOBS" ffmpeg >/dev/null
"$TC/bin/llvm-strip" -o "$OUT/libffmpeg.so" ffmpeg
echo "Built $(du -h "$OUT/libffmpeg.so" | cut -f1) $OUT/libffmpeg.so"
