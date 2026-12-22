# 리팩토링 5단계: 스크래핑 사이드카 계획

**Spec:** `docs/superpowers/specs/2026-12-22-modular-refactoring-design.md`의 5단계

**목표:** 함수 하나인 `scrape-fanding.js`를 단계별 모듈로 나누고, 실패 원인을 한글 문구가 아닌 오류 코드로 Java에 넘긴다.

## 지킬 것

- 성공 응답의 모양, 단계 순서, 대기 시간, 셀렉터는 그대로 둔다.
- 단위 테스트는 `npm ci` 없이 돈다. 테스트 대상 모듈은 `puppeteer`를 불러오지 않는다.
- 두 컨테이너의 버전이 달라도 된다. 옛 Java는 새 응답의 `code`를 무시하고, 새 Java는 `code`가 없으면 문구로 판별한다.

## 파일

| 파일 | 역할 |
|---|---|
| `scrape-error.js` | `ScrapeError(code, message)`, `toFailure(err)`(실패 출력), `failureCode(stdout)`(자식 출력에서 코드 추출) |
| `fanding-login.js` | `login(page, { email, password }, settleMs)` |
| `latest-post.js` | `latestPostUrl(posts)`(순수), `findLatestPostUrl(page, log)` |
| `post-page.js` | `parsePostDate(raw)`(순수), `readPost(browser, page, url, log)` |
| `scrape-fanding.js` | 환경변수 확인, 브라우저 수명, 위 단계 호출, JSON 출력 |
| `scrape-server.js` | 자식이 실패하면 응답 최상위에 `code`를 넣는다 |

## 오류 코드

알림 요약이 있는 원인에만 코드를 준다. 그 밖의 실패는 `code: null`이고 지금처럼 일반 요약이 붙는다.

| 코드 | 요약(기존 문구 유지) |
|---|---|
| `BROWSER_LAUNCH_FAILED` | 브라우저 실행 실패 (Chromium/Puppeteer) |
| `LOGIN_FAILED` | Fanding 로그인 실패 |
| `POST_IMAGE_NOT_FOUND` | Fanding 게시글 이미지 없음 |

## 작업

- [ ] 1. 사이드카: 테스트(코드 추출, 로그인 실패, 최신 글 선택, 날짜 해석, 이미지 없음)를 먼저 쓰고 모듈을 나눈다
- [ ] 2. Java: `ScrapeResponse.code`, `SidecarFailure`를 코드 우선·문구 fallback으로 바꾼다. 500 본문이 JSON이 아니어도 원래 오류를 잃지 않는다
- [ ] 3. 실제 Chrome으로 로컬 페이지를 읽어 분리 전후 결과를 비교한다
- [ ] 4. `playwright-server/CLAUDE.md` 갱신, 전체 검사, 리뷰 1회(`f5fdc07`과 전송 차단 보강 포함), 로컬 main 병합

## 다음 배포에서

- 문구 fallback(`SidecarFailure.summarizeByText`)을 지운다. 5단계가 두 컨테이너 모두 운영에 올라간 뒤에 한다
