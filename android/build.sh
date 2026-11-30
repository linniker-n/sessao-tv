#!/bin/sh
# Gera o APK do Sessão.   Uso: VC=19 VN=1.5.0 ./build.sh
# Precisa de: Java 17+, aapt, zipalign e apksigner (Ubuntu: apt install aapt zipalign apksigner),
# tools/android-29.jar e tools/d8.jar (D8 do Android, vem dentro do jadx-all.jar).
# Na primeira vez: ./tools/baixar-ferramentas.sh e ./tools/extrair-do-apk.sh <sessao-tv.apk>
# (bibliotecas Media3 1.4.1 + Guava já compiladas, ícone e logo saem do APK publicado).
set -e
cd "$(dirname "$0")"
VC=${VC:-18}; VN=${VN:-1.4.1}
AJ=tools/android-29.jar
D8JAR=${D8JAR:-tools/d8.jar}
KS=${KEYSTORE:-keystore/sessao.keystore}
rm -rf build && mkdir -p build/gen build/cls build/dex
# a interface (index.html) que vai junto no APK é a mesma do site
[ -f ../index.html ] && cp ../index.html assets/index.html
aapt package -f -m --no-crunch -J build/gen -M AndroidManifest.xml -S res -A assets -I $AJ \
  --min-sdk-version 24 --target-sdk-version 29 --version-code $VC --version-name $VN -F build/base.apk
javac -nowarn -Xlint:none --release 8 -encoding UTF-8 -d build/cls -cp $AJ:libs/media3-deps.jar $(find src -name '*.java')
java -cp $D8JAR com.android.tools.r8.D8 --release --min-api 24 --lib $AJ --output build/dex \
  $(find build/cls -name '*.class') libs/media3-deps.dex
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes*.dex)
zipalign -f -p 4 build/unsigned.apk build/aligned.apk
apksigner sign --ks $KS --ks-key-alias sessao --ks-pass pass:${KEYPASS:-sessao123} --out build/sessao-tv.apk build/aligned.apk
apksigner verify build/sessao-tv.apk
echo "APK pronto: build/sessao-tv.apk ($VN / $VC)"
