#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
# Aislar la salida de Vite del servidor de desarrollo.
mkdir "$tmp/web"
cp -R web/{index.html,package.json,public,src,svelte.config.js,tsconfig.json,vite.config.ts} "$tmp/web/"
ln -s "$PWD/web/node_modules" "$tmp/web/node_modules"
(cd "$tmp" && cd web && bun run build)
mkdir "$tmp/servidor"
cp -R web/pocketbase/{pb_hooks,pb_migrations} "$tmp/web/pocketbase/pb_public" "$tmp/servidor/"
(
  cd "$tmp/servidor"
  find . -name '*.map' -delete
  find . -type f -print0 | LC_ALL=C sort -z | xargs -0 sha256sum | sha256sum | cut -d' ' -f1 > ../VERSION
  mv ../VERSION .
)
download() {
  local zip="pocketbase_0.40.4_linux_$1.zip" dir="app/src/$2/jniLibs/$3"
  local cache="${XDG_CACHE_HOME:-$PWD/.gradle}/pocketbase"
  mkdir -p "$cache" "$dir"
  if ! echo "$4  $cache/$zip" | sha256sum -c --status 2>/dev/null; then
    curl -fsSL --retry 3 "https://github.com/pocketbase/pocketbase/releases/download/v0.40.4/$zip" -o "$tmp/$zip"
    echo "$4  $tmp/$zip" | sha256sum -c -
    mv "$tmp/$zip" "$cache/"
  fi
  unzip -p "$cache/$zip" pocketbase > "$tmp/pocketbase"
  install -m755 "$tmp/pocketbase" "$dir/libpocketbase.so"
}
download arm64 main arm64-v8a 86095bf8ed9345954f0d2bf0a5fb9b57584ae60b77ebf3b6cd23a8003a3fd418
download amd64 debug x86_64 9042ec818570e79c3628dadcd0a756c1496d9e1173918ec409d133c02f82e5fa
mkdir -p app/src/main/assets
rm -rf app/src/main/assets/servidor
mv "$tmp/servidor" app/src/main/assets/
