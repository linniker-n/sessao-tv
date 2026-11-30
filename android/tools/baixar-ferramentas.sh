#!/bin/sh
# Baixa as ferramentas grandes que o build usa (não ficam no repositório).
set -e
cd "$(dirname "$0")"
[ -f android-29.jar ] || curl -fL -o android-29.jar https://raw.githubusercontent.com/Sable/android-platforms/master/android-29/android.jar
if [ ! -f d8.jar ]; then   # D8 + smali (vêm dentro do jadx)
  curl -fL -o jadx.zip https://github.com/skylot/jadx/releases/download/v1.5.1/jadx-1.5.1.zip
  unzip -o -q jadx.zip lib/jadx-1.5.1-all.jar && mv lib/jadx-1.5.1-all.jar d8.jar && rmdir lib && rm jadx.zip
fi
if [ ! -d dex2jar ]; then
  curl -fL -o d2j.zip https://github.com/pxb1988/dex2jar/releases/download/v2.4/dex-tools-v2.4.zip
  unzip -o -q d2j.zip && mv dex-tools-v2.4 dex2jar && rm d2j.zip
fi
echo "Ferramentas prontas."
