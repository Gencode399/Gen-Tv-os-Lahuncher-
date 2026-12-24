#!/bin/bash
# film/fetch.sh <artifact> <folder>: the artifact of that name from the newest run that made one. (An older run may finish later.)
set -e
ID=$(gh api "repos/$GITHUB_REPOSITORY/actions/artifacts?name=$1&per_page=30" -q '[.artifacts[]|select(.expired|not)]|sort_by(.workflow_run.id, .created_at)|last|.id')
mkdir -p "$2"
for i in 1 2 3; do gh api "repos/$GITHUB_REPOSITORY/actions/artifacts/$ID/zip" > /tmp/$1.zip && break; sleep 10; done
unzip -q -o /tmp/$1.zip -d "$2"; rm /tmp/$1.zip
