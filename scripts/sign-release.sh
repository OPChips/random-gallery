#!/usr/bin/env bash
# 用法: scripts/sign-release.sh <未签名.apk> <输出.apk>
# 需要环境变量 ZOETROPE_KEYSTORE(PKCS12 路径)、ZOETROPE_KEYSTORE_PASSWORD、ANDROID_HOME
set -euo pipefail
: "${ZOETROPE_KEYSTORE:?}" "${ZOETROPE_KEYSTORE_PASSWORD:?}" "${ANDROID_HOME:?}"
root="$(cd "$(dirname "$0")/.." && pwd)"
apksigner="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)/apksigner"

# lineage 证明新密钥由旧密钥授权,旧版本才能覆盖升级;v1/v2 不支持轮换,只用 v3
"$apksigner" sign \
  --ks "$ZOETROPE_KEYSTORE" --ks-key-alias zoetrope --ks-pass env:ZOETROPE_KEYSTORE_PASSWORD \
  --lineage "$root/app/signing-lineage.bin" --rotation-min-sdk-version 30 \
  --v1-signing-enabled false --v2-signing-enabled false --v3-signing-enabled true \
  --out "$2" "$1"
"$apksigner" verify --min-sdk-version 30 --print-certs "$2"
