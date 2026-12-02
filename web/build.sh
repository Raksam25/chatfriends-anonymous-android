#!/usr/bin/env bash
# Renders web/*.html into an output dir, filling the {{PLACEHOLDERS}}. Fails if any is left unset,
# so a page with "{{CONTACT_EMAIL}}" in it can never be published.
#   DEVELOPER_NAME=... CONTACT_EMAIL=... EFFECTIVE_DATE=2026-12-01 web/build.sh public
set -euo pipefail
out="${1:?usage: build.sh <output-dir>}"
here="$(cd "$(dirname "$0")" && pwd)"
for v in DEVELOPER_NAME CONTACT_EMAIL EFFECTIVE_DATE; do
  [[ -n "${!v:-}" ]] || { echo "build.sh: $v is not set" >&2; exit 1; }
done
# Values go into HTML, so refuse characters that would break out of it or the sed expression.
for v in DEVELOPER_NAME CONTACT_EMAIL EFFECTIVE_DATE; do
  [[ "${!v}" =~ ^[A-Za-z0-9\ .,@_+\'-]+$ ]] || { echo "build.sh: $v contains unsupported characters" >&2; exit 1; }
done
mkdir -p "$out"
cp "$here/style.css" "$out/"
for f in "$here"/*.html; do
  sed -e "s|{{DEVELOPER_NAME}}|${DEVELOPER_NAME}|g" \
      -e "s|{{CONTACT_EMAIL}}|${CONTACT_EMAIL}|g" \
      -e "s|{{EFFECTIVE_DATE}}|${EFFECTIVE_DATE}|g" "$f" > "$out/$(basename "$f")"
done
if grep -l '{{' "$out"/*.html; then echo "build.sh: unreplaced placeholder" >&2; exit 1; fi
cp "$out/privacy.html" "$out/index.html"
echo "built $out"
