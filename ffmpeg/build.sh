#!/bin/sh
# Builds the ffmpeg command-line tool for 64-bit Android phones (arm64-v8a) and puts it where the app ships it:
# app/src/main/jniLibs/arm64-v8a/libffmpeg.so. Android only unpacks (and lets apps run) files in that folder named
# lib*.so, so the program goes by a library's name; the app runs it as a separate process (media/Ffmpeg.kt).
#
# LGPL only (no --enable-gpl, no x264/x265, none of ffmpeg's GPL filters such as eq), so mi. Edits stays MIT. Video is encoded by the phone's own hardware
# encoders (MediaCodec, through Android's NDK); MP3 by LAME (LGPL). No network code: FFmpeg only ever reads and writes
# local files. --enable-jni is only what configure asks for before MediaCodec: run as its own process there's no Java
# VM, and FFmpeg talks to MediaCodec through the NDK (AMediaCodec) instead.
# Only what mi. Edits uses is built in (the lists below): reading the usual phone, camera and web formats, the encoders
# and containers of each export format, and the filters ExportPlan.kt writes. A new export feature that needs another
# filter or format adds it to these lists (the export then fails with "No such filter" or "Unknown encoder" until it's
# here). Decoding is FFmpeg's own, on the CPU.
# ponytail: MediaCodec decoders (needing a Java VM, so ffmpeg inside the app) would decode 4K far faster.
#
# Linked for 16 KB memory pages (-z max-page-size=16384), which newer phones use: a 4 KB-aligned binary is flagged as
# not 16 KB compatible.
#
# Usage: ffmpeg/build.sh   (needs the Android NDK; sources are downloaded into ffmpeg/build/, which git ignores)
set -e
cd "$(dirname "$0")"
FFMPEG=7.1.2
LAME=3.100
API=26
NDK=${ANDROID_NDK:-$HOME/Library/Android/sdk/ndk/27.1.12297006}
TC=$NDK/toolchains/llvm/prebuilt/darwin-x86_64
CC=$TC/bin/aarch64-linux-android$API-clang
WORK=$PWD/build
PREFIX=$WORK/prefix
OUT=$PWD/../app/src/main/jniLibs/arm64-v8a
JOBS=$(sysctl -n hw.ncpu 2>/dev/null || nproc)

DECODERS=h264,hevc,vp8,vp9,mpeg4,h263,mpeg1video,mpeg2video,mjpeg,prores,gif,aac,aac_latm,mp3,mp3float,mp2,flac,opus,vorbis,alac,ac3,eac3,amrnb,amrwb,wmav1,wmav2,adpcm_ima_wav,pcm_s16le,pcm_s16be,pcm_s24le,pcm_s32le,pcm_f32le,pcm_u8,pcm_mulaw,pcm_alaw
ENCODERS=h264_mediacodec,hevc_mediacodec,vp8_mediacodec,vp9_mediacodec,aac,libmp3lame,flac,opus,vorbis,pcm_s16le,gif,mpeg4
DEMUXERS=mov,matroska,mp3,aac,wav,flac,ogg,avi,mpegts,mpegps,amr,asf,flv,gif
# muxers: each export format's container, null (checks), and pcm_s16le: raw samples for the waveforms (media/Waveform.kt)
MUXERS=mp4,mov,ipod,matroska,webm,gif,mp3,wav,flac,ogg,opus,null,pcm_s16le
PARSERS=h264,hevc,vp8,vp9,mpeg4video,mpegvideo,mjpeg,aac,aac_latm,mpegaudio,flac,opus,vorbis,ac3
BSFS=extract_extradata,h264_mp4toannexb,hevc_mp4toannexb,aac_adtstoasc,vp9_superframe,h264_metadata,hevc_metadata,null
FILTERS=setpts,asetpts,fps,scale,pad,setsar,format,aformat,lutyuv,hue,colorchannelmixer,color,anullsrc,trim,atrim,aresample,asetrate,atempo,volume,afade,concat,xfade,acrossfade,adelay,amix,loudnorm,tpad,split,asplit,palettegen,paletteuse,null,anull,nullsink,anullsink,transpose,hflip,vflip,rotate,sine,testsrc2,smptebars

mkdir -p "$WORK/src" "$PREFIX" "$OUT"
cd "$WORK/src"
[ -d ffmpeg-$FFMPEG ] || { curl -sL https://ffmpeg.org/releases/ffmpeg-$FFMPEG.tar.xz | tar xJ; }
[ -d lame-$LAME ] || { curl -sL https://downloads.sourceforge.net/project/lame/lame/$LAME/lame-$LAME.tar.gz | tar xz; }

# ---- LAME (MP3 encoding), a static library
if [ ! -f "$PREFIX/lib/libmp3lame.a" ]; then
  cd lame-$LAME
  ./configure --host=aarch64-linux-android --prefix="$PREFIX" --disable-shared --enable-static --disable-frontend \
    --disable-decoder CC="$CC" AR="$TC/bin/llvm-ar" RANLIB="$TC/bin/llvm-ranlib" CFLAGS="-O2 -fPIC" >/dev/null
  make -j"$JOBS" >/dev/null && make install >/dev/null
  cd ..
fi

# ---- FFmpeg: the ffmpeg tool, statically linked against its own libraries, with mi. Edits' fixes (../../patches)
cd ffmpeg-$FFMPEG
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
  --enable-jni --enable-mediacodec --enable-libmp3lame \
  --extra-cflags="-I$PREFIX/include -O2" --extra-ldflags="-L$PREFIX/lib -Wl,-z,max-page-size=16384" --extra-libs="-lmediandk -landroid -lm" \
  >/dev/null
make -j"$JOBS" ffmpeg >/dev/null
"$TC/bin/llvm-strip" -o "$OUT/libffmpeg.so" ffmpeg
echo "Built $(du -h "$OUT/libffmpeg.so" | cut -f1) $OUT/libffmpeg.so"
