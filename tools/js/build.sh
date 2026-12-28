#!/bin/sh
# Rebuilds the two libraries plugins may ask for (both MIT): cheerio reads web pages, crypto-js decrypts.
# Needs Node. Usage: tools/js/build.sh
set -e
OUT=$(cd "$(dirname "$0")/../../app/src/main/assets/js" && pwd)
DIR=$(mktemp -d)
cd "$DIR"
npm init -y > /dev/null
npm install --silent cheerio@1.0.0-rc.12 crypto-js@4.2.0 esbuild@0.25.10
echo "module.exports = require('cheerio/lib/slim');" > cheerio.js
echo "module.exports = require('crypto-js');" > crypto.js
# QuickJS has everything of ES2020. `crypto` of Node is not there, the browser one is.
npx esbuild cheerio.js --bundle --minify --format=cjs --platform=neutral --main-fields=main --target=es2020 --legal-comments=none --outfile="$OUT/cheerio.js"
npx esbuild crypto.js --bundle --minify --format=cjs --platform=neutral --main-fields=main --external:crypto --target=es2020 --legal-comments=none --outfile="$OUT/crypto-js.js"
rm -rf "$DIR"
