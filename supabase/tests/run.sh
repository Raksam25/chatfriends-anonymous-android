#!/usr/bin/env bash
# Applies every migration to a THROWAWAY PostGIS database and runs each SQL test file
# (tests/phase*.sql) in its own fresh database. Needs Docker and the postgis/postgis:15-3.4 image.
# The container has no network access and nothing here touches a real Supabase project.
#   ./supabase/tests/run.sh
# Optional, for proving the tests catch regressions:
#   EXCLUDE=0009 ./supabase/tests/run.sh      skip migrations whose filename matches the regex
#   CONTINUE=1   ./supabase/tests/run.sh      keep going after a failed check and report them all
set -u
HERE="$(cd "$(dirname "$0")" && pwd)"
MIG="$HERE/../migrations"
NAME=cf-sql-test

docker rm -f "$NAME" >/dev/null 2>&1
docker run -d --name "$NAME" -e POSTGRES_PASSWORD=x --network none postgis/postgis:15-3.4 >/dev/null || exit 1
trap 'docker rm -f "$NAME" >/dev/null 2>&1' EXIT
P="docker exec -i $NAME psql -U postgres"

# The image first runs a temporary init server (unix socket only) and then restarts. Only the
# final server listens on TCP, so wait on 127.0.0.1 to avoid racing the restart.
until $P -h 127.0.0.1 -qtAc "select 1" >/dev/null 2>&1; do :; done

# Roles are cluster-wide, so the stub must tolerate being applied once per database.
status=0
n=0
for test in "$HERE"/phase*.sql; do
  n=$((n + 1))
  db="cf$n"
  echo "=== $(basename "$test") ==="
  $P -qc "create database $db template template0" -c "alter database $db set search_path = public, extensions" >/dev/null
  for f in "$HERE/00_supabase_stub.sql" "$MIG"/*.sql "$HERE/01_helpers.sql"; do
    [[ -n "${EXCLUDE:-}" && "$(basename "$f")" =~ $EXCLUDE ]] && continue
    out=$($P -d "$db" -v ON_ERROR_STOP=1 -q -f - < "$f" 2>&1 | grep -v 'NOTICE\|wal_level\|^$')
    [ -n "$out" ] && { echo "SETUP FAILED: $(basename "$f")"; echo "$out"; exit 1; }
  done
  { [ -n "${CONTINUE:-}" ] && sed 's/^\\set ON_ERROR_STOP on/\\set ON_ERROR_STOP off/' "$test" || cat "$test"; } \
    | $P -d "$db" -f - 2>&1 | grep -v '^$' | sed 's/^psql:<stdin>:[0-9]*: //'
  # stage 1 of the pipeline is psql ({ ... } is stage 0); a failed check makes it exit non-zero
  [ "${PIPESTATUS[1]}" -ne 0 ] && status=1
done
exit $status
