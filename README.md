# slime-adventure

슬라임 어드벤처 — 3D 블록 샌드박스 슬라임 모험 게임 (단일 `index.html`).

- 배포: https://slime.akma.work (Hostinger VPS, `docker-compose.yml` 참고)
- 서버의 fetcher 컨테이너가 이 저장소의 `index.html`을 60초마다 내려받으므로, `main`에 푸시하면 자동 반영됩니다.

## 계정 / 저장 슬롯
- `server/server.py`: 회원가입·로그인·슬롯 3개 저장 API (Python 표준 라이브러리 + SQLite, `/data` 볼륨).
- 비밀번호는 PBKDF2-SHA256(솔트)로 해시되어 저장되고, 로그인 토큰은 해시만 저장됩니다.
- 서버 코드를 바꾼 뒤에는 `api` 컨테이너를 재시작해야 반영됩니다.

## 안드로이드 앱 (APK)
- `slime-adventure.apk`: https://slime.akma.work 를 전체 화면 WebView 로 여는 래퍼 앱 (게임 업데이트는 웹 배포만으로 자동 반영, 앱은 다시 설치할 필요 없음). 인터넷 필요.
- 소스: `android/` (Gradle, minSdk 24 / targetSdk 34). 빌드: Android SDK(platform 34, build-tools 34.0.0) 설치 후
  `SLIME_KEYSTORE=<키스토어> SLIME_KS_PASS=<비밀번호> gradle assembleRelease` → `android/app/build/outputs/apk/release/app-release.apk` 를 `slime-adventure.apk` 로 복사.
- 서명 키스토어는 저장소에 넣지 않았어요. 같은 키로 서명해야 기존 설치 위에 업데이트됩니다.
- 시작 화면의 "안드로이드 앱 다운로드" 링크는 앱 안에서는 숨겨져요(User-Agent `SlimeAdventureApp`).

### 앱 자동 업데이트
- 앱 실행 시 `android/latest.json` 의 `versionCode` 를 확인해, 설치된 앱보다 높으면 업데이트 안내를 띄우고 `slime-adventure.apk` 를 내려받아 설치합니다. (게임 내용 자체는 웹 배포로 항상 최신)
- 새 앱 버전을 낼 때: `android/app/build.gradle` 의 `versionCode/versionName` 올리기 → 같은 키로 서명해 빌드 → `slime-adventure.apk` 교체 → `android/latest.json` 의 `versionCode/versionName/notes` 갱신 후 푸시. `minVersionCode` 가 설치된 버전보다 크면 필수 업데이트(나중에 불가)로 표시됩니다.

## Windows 11 앱
- `SlimeAdventure-Setup.exe`: 설치 프로그램 (관리자 권한 불필요, 사용자 폴더에 설치 + 바탕화면/시작 메뉴 바로가기). 서명되지 않은 설치 파일이라 처음 실행 시 SmartScreen 경고가 뜰 수 있어요 ("추가 정보" → "실행").
- 소스: `windows/` (Electron). https://slime.akma.work 를 전용 창으로 열고, GPU 가속 옵션(D3D11, 고성능 GPU 우선)을 켜요. F11 전체화면, F5 새로고침. 게임 내용은 웹 배포만으로 항상 최신이에요.
- 빌드: `cd windows && ./build.sh` (node, npm, `apt install nsis` 필요) → `windows/dist/SlimeAdventure-Setup.exe` 를 저장소 루트로 복사. 앱 버전을 올리면 `windows/latest.json` 의 `version` 도 올리세요 (앱이 시작할 때 확인해서 새 버전 안내).
