#!/usr/bin/env bash
# Always report independent failures from the same APK. A failure in any
# requested suite blocks the verification result.
set -euo pipefail
# Select a fixed regression group. The marker is never run as a command.
case "$(head -n1 astra/VERIFY)" in
    "Astra 1.5 / controls") exec bash astra/check-effects.sh controls ;;
    "Astra 1.5 / effects") set -- effects "$@" ;;
    "Astra 1.5 / filter cuts") set -- export ownership reverse camera ;;
    "Astra 1.5 / turns") set -- export ownership turn media playback movie rows ;;
    "Astra 1.5 / reverse") set -- export ownership overlap reverse camera photo ;;
    "Astra 1.5 / motion") set -- export overlap movie camera photo ;;
    "Astra 1.5 / depth") set -- export overlap movie ownership photo camera ;;
    "Astra 1.5 / editor") set -- export ownership overlap movie photo ;;
    "Astra 1.5 / playback") set -- export movie media playback ;;
    "Astra 1.5 / tools") set -- camera rows photo media playback ;;
    "Astra 1.5 / build 1") set -- export selection overlap reverse camera photo ;;
    "Astra 1.5 / complete") set -- export ownership media turn overlap reverse movie rows camera playback photo ;;
esac
apk="out/Glowmotion Astra 1.5.apk"
digest=$(sha256sum "$apk" | cut -d' ' -f1)
checks="${RUNNER_TEMP:-$PWD/out}"
result=0
for suite in "$@"; do
    echo "Starting $suite"
    case "$suite" in effects|export|selection|overlap|reverse|movie|turn|camera|media|playback|rows|photo|ownership) ;; *) exit 2 ;; esac
    proof="$checks/astra-${suite}.passed"
    rm -f -- "$proof"
    if bash astra/check-device.sh "$suite" && [[ "$digest" == "$(sha256sum "$apk" | cut -d' ' -f1)" ]]; then
        printf '%s\n' "$digest" > "$proof"
    else
        echo "::error::Failed $suite"
        result=1
        # All subsequent selection checks require these fixtures and the patched DEX.
        if [[ "$suite" == selection ]]; then exit 1; fi
    fi
done
exit "$result"
