# slime-adventure

슬라임 어드벤처 — 3D 블록 샌드박스 슬라임 모험 게임 (단일 `index.html`).

- 배포: https://slime.akma.work (Hostinger VPS, `docker-compose.yml` 참고)
- 서버의 fetcher 컨테이너가 이 저장소의 `index.html`을 60초마다 내려받으므로, `main`에 푸시하면 자동 반영됩니다.

## 계정 / 저장 슬롯
- `server/server.py`: 회원가입·로그인·슬롯 3개 저장 API (Python 표준 라이브러리 + SQLite, `/data` 볼륨).
- 비밀번호는 PBKDF2-SHA256(솔트)로 해시되어 저장되고, 로그인 토큰은 해시만 저장됩니다.
- 서버 코드를 바꾼 뒤에는 `api` 컨테이너를 재시작해야 반영됩니다.
