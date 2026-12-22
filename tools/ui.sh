#!/bin/sh
# Помощники для проверки на эмуляторе: . tools/ui.sh; tap "Текст"; bounds "Текст"
A="/d/Android/Sdk/platform-tools/adb.exe -s emulator-5554"
dump(){ MSYS_NO_PATHCONV=1 $A shell "uiautomator dump /sdcard/u.xml >/dev/null 2>&1; cat /sdcard/u.xml" | sed 's|>|>\n|g'; }
bounds(){ dump | grep -E "(text|content-desc)=\"$1" | sed -n "${2:-1}p" | grep -oE 'bounds="[^"]*"' | grep -oE '[0-9]+' | tr '\n' ' '; }
tap(){ set -- $(bounds "$1" "$2"); [ -n "$4" ] && $A shell input tap $((($1+$3)/2)) $((($2+$4)/2)) || echo "нет на экране"; }
texts(){ dump | grep -oE 'text="[^"]+"' ; }
# ask "вопрос": открыть карточку сразу с текстом (работает только в отладочной сборке)
ask(){ printf 'am start -n app.nortex.ask.debug/app.nortex.ask.AskActivity --es question "%s" >/dev/null\n' "$1" | $A shell sh; }
# wait_for "текст" [секунд]: дождаться текста на экране
wait_for(){ i=0; while [ $i -lt "${2:-12}" ]; do texts | grep -q "$1" && return 0; i=$((i+1)); done; echo "не дождался: $1"; return 1; }
