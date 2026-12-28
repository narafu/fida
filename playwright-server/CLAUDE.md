# playwright-server

Node.js 사이드카 — Java로 이식 금지.

## Commands

```bash
npm ci && npx puppeteer browsers install chrome   # 의존성 + 고정 Chrome for Testing(~/.cache/puppeteer). Node 26 동봉 npm 11.21은 allowScripts에 없는 puppeteer postinstall을 돌리지 않아 직접 받는다
node --env-file=../.env scrape-server.js   # HTTP 서버 기동 (포트 3000)
node --env-file=../.env scrape-fanding.js  # 스크래퍼 직접 실행 (디버그용)
npm test                # 순수 함수 단위 테스트(test/, node --test) — 브라우저·npm ci 불필요, CI·배포 verify에서도 돈다
```

## API

- `GET /health` — 시작 시 브라우저 기동 셀프테스트 성공 후 200, 진행 중·실패면 503 (`status: starting | browser launch failed`)
- `GET /scrape` — fanding.kr 최신 게시물 스크래핑. 응답: `{ success, postTitle, postDate, postUrl, images: [{ base64, mimeType, width, height }] }` (`postDate`는 페이지에서 못 찾으면 null — Java는 제목 날짜를 먼저 쓰고, 둘 다 없으면 실패 처리) / 실패: `{ success: false, code, error, status, signal, stdout, stderr }`
- 스크래핑 진행 중 새 스크래핑 요청은 503 `{ success: false, error: "scrape already in progress" }` (동시 실행 방지)

`code`는 실패 알림 요약이 있는 원인에만 붙고(`scrape-error.js`의 `CODES`) 나머지는 null이다. 코드를 바꾸면 Java `SidecarFailure`를 함께 고친다.

## 구조

- `scrape-server.js`(HTTP, 자식 프로세스 실행) → `scrape-fanding.js`(브라우저 수명·단계 순서·JSON 출력) → `fanding-login.js` / `latest-post.js` / `post-page.js`(→ `post-images.js`). 느린 날의 추가 대기는 `page-wait.js`
- 단위 테스트가 `npm ci` 없이 돌도록 `puppeteer`는 `browser.js`에서만 불러온다

## Environment Variables

- `FANDING_EMAIL` / `FANDING_PASSWORD` — fanding.kr 로그인 (필수). Chrome에는 넘기지 않는다(`browser-env.js`)

## Gotchas

- 느린 날 대비: 기존 고정 대기(로그인 3초, 게시글 1초) 뒤에도 로그인 버튼이 남아 있으면 사라지기를 최대 10초, 본문 이미지가 없으면 나타나기를 최대 10초 + 네트워크 유휴를 최대 10초 더 기다린 뒤 다시 판정한다. 끝내 안 되면 같은 오류 코드(`LOGIN_FAILED`·`POST_IMAGE_NOT_FOUND`)로 실패한다. 추가 대기는 합쳐 최대 30초라 평소 약 91초에 더해도 `execFile` 170초 안이다 — 늘리려면 이 합을 다시 따진다
- 본문 이미지는 요소 스크린샷이 아니라 페이지가 받은 이미지 응답 원본을 PNG로 바꿔 보낸다(`post-images.js`). 스크린샷은 고정 헤더·팝업 iframe이 겹치거나 측정·캡처 사이 레이아웃이 바뀌면 엉뚱한 영역이 찍힌다(2026-08-14 미션 팝업, 2026-12-16 15:28 밀린 캡처). 원본을 확인하지 못하면(응답 없음·로딩 실패·크기 불일치) 스크래핑을 실패시켜 07:20 재시도를 태운다 — 스크린샷 fallback을 다시 넣지 않는다
- 베이스 `node:26-slim`(Debian trixie). 브라우저는 puppeteer에 고정된 Chrome for Testing을 빌드 시 `/app/.cache/puppeteer`에 받는다(`npx puppeteer browsers install chrome --install-deps`) — apt `chromium`·`PUPPETEER_EXECUTABLE_PATH`로 되돌리지 않는다(빌드마다 브라우저 버전이 조용히 바뀐다). 브라우저 버전을 올리려면 puppeteer를 올리고 lock을 다시 만든다
- healthcheck는 `wget`/`curl`에 기대지 않고 node로 한다(Chrome 의존성으로 `wget`이 딸려 들어오지만 그 목록은 Chrome 빌드가 정한다) → `["CMD","node","-e","require('http').get('http://localhost:3000/health',r=>process.exit(r.statusCode===200?0:1)).on('error',()=>process.exit(1))"]`
- `npm ci`는 `package-lock.json` 필수 → 없으면 `playwright-server/`에서 `npm install --package-lock-only`로 생성
- `.gitignore`의 `.env*` 패턴이 `.env.example`도 차단 → `!.env.example` 예외 필요
