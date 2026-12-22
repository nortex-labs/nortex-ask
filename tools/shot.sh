#!/bin/sh
# Скриншот эмулятора: tools/shot.sh файл.png
A=/d/Android/Sdk/platform-tools/adb.exe
"$A" -s emulator-5554 exec-out screencap -p > "$1.full.png" && magick "$1.full.png" -resize 40% "$1" && rm "$1.full.png"
