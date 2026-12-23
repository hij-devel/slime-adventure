#!/bin/bash
# Windows 설치 파일 빌드 (Linux): Electron 앱 패키징 -> NSIS 설치 프로그램
#  필요: node/npm, makensis (apt install nsis)
set -e
cd "$(dirname "$0")"
VER=$(node -p "require('./package.json').version")
[ -d node_modules ] || npm install --no-audit --no-fund
rm -rf dist
npx electron-builder --win dir --x64          # dist/win-unpacked 만 생성 (wine 불필요)
STAGE=$(mktemp -d)
cp -r dist/win-unpacked/. "$STAGE/"
mv "$STAGE/슬라임 어드벤처.exe" "$STAGE/SlimeAdventure.exe"
makensis -V2 -DSRC="$STAGE" -DVERSION="$VER" -DOUT="$PWD/dist/SlimeAdventure-Setup.exe" -DICON="$PWD/build/icon.ico" installer/installer.nsi
echo "built dist/SlimeAdventure-Setup.exe ($VER)"
