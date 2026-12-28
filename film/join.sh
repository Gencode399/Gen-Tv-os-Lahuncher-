#!/bin/bash
# film/join.sh <width> <parts>: puts the rendered parts and the music together, into film-out/ and a small copy in look/.
set -eo pipefail
exec 2>&1
command -v ffmpeg montage || { sudo apt-get update -qq; sudo apt-get install -yqq ffmpeg imagemagick; }
W=$1 N=$2
for ((i = 0; i < N; i++)); do P=$(printf %02d $i); film/fetch.sh part-$W-$P parts; echo "file 'parts/part-$W-$P.mkv'" >> list; done
mkdir film-out look
C="-color_primaries bt709 -color_trc bt709 -colorspace bt709 -color_range tv -movflags +faststart -c:a aac -b:a 320k"
IN="-v error -f concat -safe 0 -i list -i studio/music.wav -map 0:v -map 1:a"
if [ $W = 3840 ]; then
  ffmpeg $IN -c:v libx265 -preset medium -crf 16 -pix_fmt yuv420p10le -tag:v hvc1 -x265-params log-level=error:aq-mode=3:keyint=120 $C film-out/Gen-TV-OS-4K60-HEVC.mp4
  ffmpeg $IN -c:v libx264 -preset medium -crf 17 -pix_fmt yuv420p -profile:v high -level 5.2 -x264-params aq-mode=3 $C film-out/Gen-TV-OS-4K60.mp4
  ffmpeg $IN -vf scale=1920:-2:flags=lanczos -c:v libx264 -preset slow -crf 17 -pix_fmt yuv420p -x264-params aq-mode=3 $C film-out/Gen-TV-OS-1080p60.mp4
fi
ffmpeg $IN -vf scale=960:-2:flags=lanczos -c:v libx264 -preset slow -crf 20 -pix_fmt yuv420p $C look/film.mp4
shopt -s nullglob
for f in film-out/*.mp4 look/film.mp4; do echo "$f"; ffprobe -v error -count_packets -show_entries stream=codec_name,profile,width,height,pix_fmt,r_frame_rate,nb_read_packets:format=duration,size -of compact $f; done > join.log
ffmpeg -hide_banner -nostats -i studio/music.wav -af ebur128=peak=true -f null - 2>&1 | tail -14 >> join.log
for m in 0 1 2 3; do ffmpeg -v error -ss $((m * 15)) -t 15 -i look/film.mp4 -vf fps=4,scale=480:-2,tile=6x10 -frames:v 1 -q:v 3 look/sheet-$m.jpg; done
V=""; K=0
for x in 4.2:1.8 9.3:2.0 15.4:1.6 20:1.4 30.3:1.8 40.8:1.4 49:2.2 55.2:2.4; do V="$V[0:v]trim=${x%:*}:$(echo "${x%:*}+${x#*:}" | bc),setpts=PTS-STARTPTS[v$K];"; K=$((K + 1)); done
ffmpeg -v error -i look/film.mp4 -filter_complex "$V$(for ((i = 0; i < K; i++)); do printf '[v%d]' $i; done)concat=n=$K:v=1:a=0,fps=20,scale=720:-2:flags=lanczos" -c:v libwebp_anim -quality 62 -loop 0 look/preview.webp || echo "MISSING: preview"
ls -la look >> join.log
