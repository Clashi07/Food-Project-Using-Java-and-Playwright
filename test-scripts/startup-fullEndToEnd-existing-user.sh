#!/usr/bin/env bash
# Full end-to-end flow with an EXISTING customer (existing.user.phone in TestData.properties, default 01700000001)
# instead of a random new one. Same flow as test-suites/0-fullEndToEnd.xml.
# Usage:
#   ./test-scripts/startup-fullEndToEnd-existing-user.sh
#   ./test-scripts/startup-fullEndToEnd-existing-user.sh -Dheadless=true
#   ./test-scripts/startup-fullEndToEnd-existing-user.sh -Dexisting.user.phone=01XXXXXXXXX

set -euo pipefail

cd "$(dirname "$0")/.."

if [ ! -f "TestData.properties" ]; then
    echo "Missing TestData.properties. Copy TestData.properties.example and fill in real values." >&2
    exit 1
fi

# -DsuiteXmlFile is the property the pom's surefire config reads (extra arguments are passed straight to Maven).
mvn -DsuiteXmlFile=test-suites/0-fullEndToEndExistingUser.xml "$@" test
