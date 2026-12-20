#!/usr/bin/env bash
# Run in the selected Gradle build directory. Never retry compilation or test failures.
set -euo pipefail
scripts=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
log=$(mktemp)
trap 'rm -f "$log"' EXIT
extra=()
for attempt in 1 2 3; do
    if ./gradlew "$@" --configure-on-demand --no-daemon --max-workers=2 --console=plain "${extra[@]}" 2>&1 | tee "$log"; then
        exit 0
    else
        status=$?
    fi
    if (( attempt == 3 )) || ! grep -Eiq 'Received status code (429|50[0234])|HTTP (status|response) code: (429|50[0234])|Connection (reset|timed out)|Read timed out|Temporary failure in name resolution' "$log"; then
        exit "$status"
    fi
    # Alternate endpoints for Central. Timeouts on other repositories get backoff too.
    if (( attempt == 1 )); then
        extra=(--init-script "$scripts/central-mirror.gradle")
    else
        extra=()
    fi
    delay=$((15 * attempt + RANDOM % 10))
    echo "::warning::Transient dependency download error. Retrying in ${delay}s (attempt $((attempt + 1))/3)."
    sleep "$delay"
done
