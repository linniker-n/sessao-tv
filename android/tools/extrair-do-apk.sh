#!/bin/sh
# Tira do APK publicado as partes binárias que não ficam no GitHub:
# bibliotecas já compiladas (Media3 1.4.1 + Guava), ícone, banner e logo.
# Uso: ./tools/extrair-do-apk.sh caminho/para/sessao-tv.apk
set -e
APK=$(realpath "$1"); cd "$(dirname "$0")/.."
T=build/extrair; rm -rf $T && mkdir -p $T libs res/drawable-xhdpi assets
(cd $T && unzip -q -o "$APK" classes.dex 'res/*' assets/brand.png)
cp $T/res/drawable-xhdpi*/icon.png $T/res/drawable-xhdpi*/banner.png res/drawable-xhdpi/
cp $T/assets/brand.png assets/
java -cp tools/d8.jar com.android.tools.smali.baksmali.Main d -o $T/smali $T/classes.dex
rm -rf $T/smali/com/krio
java -Xmx3g -cp tools/d8.jar com.android.tools.smali.smali.Main a --api 24 -o libs/media3-deps.dex $T/smali
sh tools/dex2jar/d2j-dex2jar.sh -f -o libs/media3-deps.jar libs/media3-deps.dex >/dev/null 2>&1
rm -rf $T
echo "Bibliotecas e imagens extraídas de $APK"
