#!/usr/bin/env bash
# scripts/merge-dbs.sh
# Merges portal.db, institute.db, and placement.db into a single unified SQLite database
# while preserving PRIMARY KEY, AUTOINCREMENT, UNIQUE, FOREIGN KEY, and INDEX definitions.
set -e

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TARGET_DB="${1:-${DIR}/backend/database/placement_assist.db}"

if command -v python3 >/dev/null 2>&1; then
    python3 "${DIR}/scripts/merge_dbs.py" "${TARGET_DB}"
    exit 0
elif command -v python >/dev/null 2>&1; then
    python "${DIR}/scripts/merge_dbs.py" "${TARGET_DB}"
    exit 0
fi

echo "ERROR: Python 3 is required to preserve table schemas and indexes during merge." >&2
exit 1
