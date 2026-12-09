#!/bin/bash
# SPDX-FileCopyrightText: The Genie Project
# SPDX-License-Identifier: Apache-2.0
# Generates bootanimation.zip from logo.png (the Genie lamp and sparkle).
# Needs ImageMagick 6 (convert) and zip. Run from anywhere:
#   vendor/genie/bootanimation/generate.sh
#
# The lamp (gold) and the sparkle (cyan) are separated by colour and animated
# on their own:
#   part0  intro, once:   lamp fades in and rises; sparkle pops in, spinning
#   part1  loop:          sparkle twinkles (pulse, tilt, glow) until boot is done
#   part2  outro, once:   sparkle flares and fades, then the lamp fades out
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
SRC="$HERE/logo.png"
OUT="$HERE/bootanimation.zip"
BG="#00031B"            # logo background; also the screen colour in desc.txt
FPS=30
# Crop of the 1136x1136 logo around lamp + sparkle, 2:1, then scaled to OUT_W x OUT_H.
CW=1000 CH=500 CX=93 CY=288
OUT_W=800 OUT_H=400
SX=852 SY=128           # sparkle centre inside the crop

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
cd "$WORK"

convert "$SRC" -crop "${CW}x${CH}+${CX}+${CY}" +repage crop.png
# Soft alpha masks. Gold: red - blue = 0.67; cyan: blue - red = 0.70; the navy
# background is slightly blue (blue - red = 0.11), so the sparkle threshold sits
# above it, or a faint navy copy would move with the sparkle as a ghost.
convert crop.png \( +clone -fx "min(1,max(0,(r-b-0.10)/0.30))" \) \
    -alpha off -compose CopyOpacity -composite lamp.png
convert crop.png \( +clone -fx "min(1,max(0,(b-r-0.22)/0.30))" \) \
    -alpha off -compose CopyOpacity -composite sparkle.png
# Each shape is one colour: repaint it flat so the soft edges carry no navy
# (otherwise a dark ring shows where the sparkle overlaps its glow).
convert lamp.png -fill "#EFB743" -colorize 100 lamp.png
convert sparkle.png -fill "#17C5CA" -colorize 100 sparkle.png
convert sparkle.png -channel A -blur 0x14 +channel glow.png

# frame <file> <lamp alpha> <lamp dy px> <sparkle scale> <angle> <sparkle alpha> <glow alpha>
frame() {
    local out=$1 la=$2 dy=$3 ss=$4 ang=$5 sa=$6 ga=$7
    local gs
    gs=$(awk -v s="$ss" 'BEGIN{printf "%.4f", s*1.25}')
    convert -size "${CW}x${CH}" "xc:$BG" \
        \( lamp.png -channel A -evaluate multiply "$la" +channel \) \
            -geometry "+0$(printf '%+d' "$dy")" -compose over -composite \
        \( glow.png -virtual-pixel transparent -distort SRT "$SX,$SY $gs $ang" \
            -channel A -evaluate multiply "$ga" +channel \) -compose over -composite \
        \( sparkle.png -virtual-pixel transparent -distort SRT "$SX,$SY $ss $ang" \
            -channel A -evaluate multiply "$sa" +channel \) -compose over -composite \
        -resize "${OUT_W}x${OUT_H}" -depth 8 "PNG24:$out"
    # 8-bit RGB: Android's boot animation draws 16-bit PNGs (ImageMagick Q16's
    # default after compositing) as a black box.
}

# Values per frame come from awk: lamp_a dy scale angle sparkle_a glow_a
mkdir -p part0 part1 part2

# part0: 30 frames
awk 'function clamp(x){return x<0?0:(x>1?1:x)}
     function ease(x){return 1-(1-x)^3}
     function back(x){c=1.9; return 1+(c+1)*(x-1)^3+c*(x-1)^2}
     BEGIN{n=30; for(i=0;i<n;i++){t=i/(n-1);
        a=ease(clamp(t/0.6)); dy=int(14*(1-a)+0.5);
        u=clamp((t-0.45)/0.55);
        s=(u>0)?back(u):0.001; ang=-45*(1-ease(u)); sa=clamp(u*2.5); ga=0.25*u;
        printf "%s %d %.4f %.2f %.4f %.4f\n", a, dy, (s<0.001?0.001:s), ang, sa, ga}}' |
    { i=0; while read -r a dy s ang sa ga; do
        frame "part0/$(printf '%03d' $i).png" "$a" "$dy" "$s" "$ang" "$sa" "$ga"; i=$((i+1)); done; }

# part1: 36 frames, seamless loop starting where part0 ends
awk 'BEGIN{n=36; pi=3.14159265; for(i=0;i<n;i++){t=i/n; w=sin(2*pi*t);
        printf "1 0 %.4f %.2f 1 %.4f\n", 1+0.12*w, 10*w, 0.25+0.2*(w>0?w:0)}}' |
    { i=0; while read -r a dy s ang sa ga; do
        frame "part1/$(printf '%03d' $i).png" "$a" "$dy" "$s" "$ang" "$sa" "$ga"; i=$((i+1)); done; }

# part2: 18 frames
awk 'function clamp(x){return x<0?0:(x>1?1:x)}
     BEGIN{n=18; for(i=0;i<n;i++){t=(i+1)/n;
        s=1+0.8*t; ang=30*t; sa=1-t; ga=(t<0.4)?0.25+t:clamp(0.65*(1-t)/0.6);
        la=1-clamp((t-0.3)/0.7);
        printf "%.4f 0 %.4f %.2f %.4f %.4f\n", la, s, ang, sa, ga}}' |
    { i=0; while read -r a dy s ang sa ga; do
        frame "part2/$(printf '%03d' $i).png" "$a" "$dy" "$s" "$ang" "$sa" "$ga"; i=$((i+1)); done; }

cat > desc.txt <<EOF
$OUT_W $OUT_H $FPS
c 1 0 part0 $BG
c 0 0 part1 $BG
c 1 0 part2 $BG
EOF

# Boot animations must be stored uncompressed.
rm -f "$OUT"
zip -0 -q -r "$OUT" desc.txt part0 part1 part2
# Preview for humans (not installed).
convert -delay $((100 / FPS)) -loop 0 part0/*.png part1/*.png part1/*.png part2/*.png \
    -resize 50% "$HERE/preview.gif"
echo "wrote $OUT ($(du -h "$OUT" | cut -f1)), preview.gif"
# Lineage's genrule copies TARGET_BOOTANIMATION without declaring it as an input,
# so an existing build keeps the old copy. In the build tree, before rebuilding:
echo "then, in the build tree: rm -rf out/soong/.intermediates/vendor/lineage/bootanimation" \
     "out/target/product/*/product/media/bootanimation.zip"
