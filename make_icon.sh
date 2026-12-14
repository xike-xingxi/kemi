#!/bin/bash
# 把一张图做成可密的完整图标集。
# 用法: bash make_icon.sh /path/to/图片.png
# 依赖: ImageMagick（magick 命令）
set -e
SRC="$1"
# 星D10：预检 magick + 源图；临时目录生成后整体替换，
# 中途失败不毁旧图标（旧版原地覆盖，失败留半套）
command -v magick >/dev/null 2>&1 || {
  echo "缺 ImageMagick（magick 命令），先装好再生成图标"; exit 1; }
[ -n "$SRC" ] && [ -f "$SRC" ] || { echo "找不到图片: $SRC"; exit 1; }
cd "$(dirname "$0")"
SRC="$(cd "$(dirname "$SRC")" && pwd)/$(basename "$SRC")"
TMP_ICON="$(mktemp -d)"
trap 'rm -rf "$TMP_ICON"' EXIT

# 普通图标尺寸（每档对应 dpi）
declare -A SIZES=( [mdpi]=48 [hdpi]=72 [xhdpi]=96 [xxhdpi]=144 [xxxhdpi]=192 )

for dpi in "${!SIZES[@]}"; do
    px=${SIZES[$dpi]}
    mkdir -p "$TMP_ICON/mipmap-$dpi"
    # 普通图标：直接缩放
    magick "$SRC" -resize ${px}x${px}^ -gravity center -extent ${px}x${px} \
        "$TMP_ICON/mipmap-$dpi/ic_launcher.png"
    # 圆形图标：真圆形遮罩裁切，不再复制方形图
    magick "$TMP_ICON/mipmap-$dpi/ic_launcher.png" \
        \( +clone -alpha extract -draw "fill black polygon 0,0 0,$px $px,0 fill white circle $((px/2)),$((px/2)) $((px/2)),0" \) \
        -alpha off -compose CopyOpacity -composite \
        "$TMP_ICON/mipmap-$dpi/ic_launcher_round.png"
done

# 自适应图标前景：108dp 的画布，内容只占中间 72dp（安全区）
# 所以图要缩放成 72/108 = 66.7%，四周留透明
for dpi in "${!SIZES[@]}"; do
    px=${SIZES[$dpi]}
    canvas=$(( px * 108 / 48 ))
    inner=$(( px * 72 / 48 ))
    mkdir -p "$TMP_ICON/mipmap-$dpi"
    magick "$SRC" -resize ${inner}x${inner}^ -gravity center -extent ${inner}x${inner} \
        -background none -gravity center -extent ${canvas}x${canvas} \
        "$TMP_ICON/mipmap-$dpi/ic_launcher_fore.png"
done

# 全部生成成功才整体替换 res/（星D10）
for dpi in "${!SIZES[@]}"; do
    mkdir -p "res/mipmap-$dpi"
    cp "$TMP_ICON/mipmap-$dpi/"*.png "res/mipmap-$dpi/"
done
echo "图标已生成:"
ls -1 res/mipmap-*/ic_launcher*.png | head -20
