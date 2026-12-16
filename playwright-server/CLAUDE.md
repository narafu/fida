# playwright-server

Node.js 사이드카 — Java로 이식 금지.

## Commands

```bash
node scrape-server.js   # HTTP 서버 기동 (포트 3000)
node scrape-fanding.js  # 스크래퍼 직접 실행 (디버그용)
```

## API

- `GET /health` — 시작 시 Chromium 기동 셀프테스트 성공 후 200, 진행 중·실패면 503 (`status: starting | browser launch failed`)
- `GET /scrape` — fanding.kr 최신 게시물 스크래핑. 응답: `{ success, postTitle, postDate, postUrl, images: [{ base64, mimeType }] }` / 실패: `{ success: false, error, status, signal, stdout, stderr }`
- 스크래핑 진행 중 새 스크래핑 요청은 503 `{ success: false, error: "scrape already in progress" }` (동시 실행 방지)

## Environment Variables

- `FANDING_EMAIL` / `FANDING_PASSWORD` — fanding.kr 로그인 (필수)

## Gotchas

- 본문 이미지는 요소 스크린샷이 아니라 페이지가 받은 이미지 응답 원본을 PNG로 바꿔 보낸다(`post-images.js`). 스크린샷은 고정 헤더·팝업 iframe이 겹치거나 측정·캡처 사이 레이아웃이 바뀌면 엉뚱한 영역이 찍힌다(2026-08-14 미션 팝업, 2026-12-16 15:28 밀린 캡처). 원본을 확인하지 못하면(응답 없음·로딩 실패·크기 불일치) 스크래핑을 실패시켜 07:20 재시도를 태운다 — 스크린샷 fallback을 다시 넣지 않는다
- `node:20-slim`에 `wget`/`curl` 없음 → healthcheck는 `["CMD","node","-e","require('http').get('http://localhost:3000/health',r=>process.exit(r.statusCode===200?0:1)).on('error',()=>process.exit(1))"]`
- `npm ci`는 `package-lock.json` 필수 → 없으면 `playwright-server/`에서 `npm install --package-lock-only`로 생성
- `.gitignore`의 `.env*` 패턴이 `.env.example`도 차단 → `!.env.example` 예외 필요
