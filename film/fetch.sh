#!/bin/bash
# film/fetch.sh <artifact> <folder>: the artifact of that name from the newest run that made one. (An older run may finish later.)
set -e
RUN=${FILM_RUN_ID:-${GITHUB_RUN_ID:-}}
if [ -n "$RUN" ]; then
  ID=$(gh api "repos/$GITHUB_REPOSITORY/actions/runs/$RUN/artifacts?per_page=100" -q --arg name "$1" '[.artifacts[]|select(.name == $name and (.expired|not))]|sort_by(.created_at)|last|.id // empty')
  [ -n "$ID" ] || { echo "MISSING: $1 from run $RUN"; exit 1; }
else
  ID=$(gh api "repos/$GITHUB_REPOSITORY/actions/artifacts?name=$1&per_page=30" -q '[.artifacts[]|select(.expired|not)]|sort_by(.workflow_run.id, .created_at)|last|.id')
fi
mkdir -p "$2"
for i in 1 2 3; do gh api "repos/$GITHUB_REPOSITORY/actions/artifacts/$ID/zip" > /tmp/$1.zip && break; sleep 10; done
unzip -q -o /tmp/$1.zip -d "$2"; rm /tmp/$1.zip
