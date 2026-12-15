#!/usr/bin/env bash
set -euo pipefail
umask 077
repo=Ayanabyte/ONE.tv
for cmd in gh keytool openssl base64; do command -v "$cmd" >/dev/null || { echo "Falta $cmd"; exit 1; }; done
gh auth status --hostname github.com || gh auth login --hostname github.com --web
dir="$HOME/.onetv-signing"
mkdir -p "$dir"
cd "$dir"
if [[ ! -e onetv.p12 ]]; then
  names=$(gh secret list -R "$repo" --json name --jq '.[].name')
  if grep -qx ONETV_SIGNING <<<"$names"; then echo "Ya existe una clave remota. Recupera la copia original."; exit 1; fi
  openssl rand -hex 32 > password
  keytool -genkeypair -alias onetv -storetype PKCS12 -keystore onetv.p12 -storepass:file password -keyalg RSA -keysize 3072 -validity 36500 -dname "CN=One.tv, O=Ayanabyte"
fi
keytool -list -keystore onetv.p12 -storepass:file password -alias onetv
{ printf '%s:' "$(cat password)"; base64 < onetv.p12 | tr -d '\n'; } | gh secret set ONETV_SIGNING -R "$repo"
echo "Guarda una copia privada y cifrada de $dir con ambos archivos."
gh workflow run build.yml --ref main -R "$repo"
