#!/usr/bin/env bash
# Always report independent failures from the same APK. A failure in any
# requested suite blocks the verification result.
set -eu
result=0
for suite in "$@"; do
    echo "Starting $suite"
    if ! bash astra/check-device.sh "$suite"; then
        echo "::error::Failed $suite"
        result=1
    fi
done
exit "$result"
