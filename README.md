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
