#!/bin/bash
# Stores files as one git blob and announces it, for readers that cannot reach Actions artifacts.
N=$1; shift
tar czf /tmp/$N.tgz --ignore-failed-read "$@" 2>/dev/null
base64 -w0 /tmp/$N.tgz > /tmp/$N.b64
jq -n --rawfile c /tmp/$N.b64 '{content:$c,encoding:"base64"}' | gh api "repos/$GITHUB_REPOSITORY/git/blobs" --input - --jq "\"::notice title=blob::$N.tgz=\" + .sha"
