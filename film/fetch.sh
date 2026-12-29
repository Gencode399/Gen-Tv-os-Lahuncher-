#!/bin/bash
# film/fetch.sh <artifact> <folder>: the artifact of that name from the newest run that made one. (An older run may finish later.)
set -e
RUN=${FILM_RUN_ID:-${GITHUB_RUN_ID:-}}
ID=""
if [ -n "$RUN" ]; then
  ID=$(gh api "repos/$GITHUB_REPOSITORY/actions/runs/$RUN/artifacts?per_page=100" -q --arg name "$1" '[.artifacts[]|select(.name == $name and (.expired|not))]|sort_by(.created_at)|last|.id // empty')
fi
# Parts made by an older run count too: the newest run that still has this name wins.
[ -n "$ID" ] || ID=$(gh api "repos/$GITHUB_REPOSITORY/actions/artifacts?name=$1&per_page=100" -q '[.artifacts[]|select(.expired|not)]|sort_by(.workflow_run.id, .created_at)|last|.id // empty')
[ -n "$ID" ] || { echo "MISSING: $1"; exit 1; }
mkdir -p "$2"
for i in 1 2 3 4 5 6; do gh api "repos/$GITHUB_REPOSITORY/actions/artifacts/$ID/zip" > /tmp/$1.zip && break; sleep 15; done
[ -s /tmp/$1.zip ] || { echo "MISSING: $1 zip"; exit 1; }
unzip -q -o /tmp/$1.zip -d "$2"; rm /tmp/$1.zip
