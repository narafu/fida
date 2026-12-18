# fida Fable 검토 진행 상황

기준: kista-api 레포의 `docs/superpowers/fable-review/CHARTER.md`
세션 이름: `fable-fida` (2026-11-12). 규모가 작아 1회 검토로 끝냈다.

운영 호스트: **kista-server**(`/opt/fida`, 컨테이너 `fida`·`fida-playwright-server`). `fida-server`(168.110.113.178)는 대기 호스트다(kista-infra README "대기 호스트 승격"). 2026-11-17 이전 전에는 fida 운영 서버였고, 아래 기록의 `fida-server`는 그때를 가리킨다.

## 완료

- [x] 측정: `findings/01`~`04` (파이프라인, KISTA 계약, 문서·배포, 서버 실측)
- [x] 지침서: `guides/01`~`04`
- [x] fable-api에 권고·cross-repo 4건 전달, fable-infra에 자원·배포 전달
- [x] 사용자 결정 (2026-11-12)
  1. 통합 여부: **별도 레포 유지(D안)**. 호스트는 kista-server로 이전(별도 확정)
  2. `POST /orders/from-image`: **삭제**
  3. GH Actions 수동 재실행(`fida-schedule.yml` + `FandingRunner`): **삭제**
  4. Google Sheets: **일단 유지**, 향후 삭제 고려

## 결정 대기

- ~~모델 고정 해제 (`03` 태스크 5 전제)~~ — 2026-12-13 해제. 재생 비교 결과에 따라 `gemini-3.8-flash`로 교체(브랜치 `feat/ocr-gemini-3.8-flash`)
- ~~Gemini 유료 키 전환~~ — 사용자 전환·선불 충전 (2026-12-13). `03` 태스크 6 quota 추적 제거 반영(chore/remove-gemini-quota). 서버의 `GEMINI_QUOTA_USAGE_PATH`(kista-infra `secrets/fida.env`)와 `.fida-state/gemini-quota-usage.json`은 배포 뒤 지워도 된다. **완료 확인(2026-12-18)**: infra `secrets/fida.env`·서버 `/opt/fida/.env` 어디에도 `GEMINI_QUOTA_USAGE_PATH`가 없고 `.fida-state/gemini-quota-usage.json`도 없다(infra 세션 읽기 전용 조회)

`04` 삭제 후보는 2026-11-12에 승인됐다. 조건부 항목인 `AGENTS.md`는 유지한다.

## 실행 순서 (새 세션에서 지침서 단위로)

1. ~~`02` 태스크 1~5~~ — 완료 (2026-11-15). GitHub Secrets 중 `fida-schedule.yml` 전용 9개는 사용자가 직접 삭제
2. ~~`03` 태스크 2·3~~ — 코드 완료 (2026-11-15, 커밋 cd286bb·8373741). ocr 테스트 이전 전후 43개, DisplayName 집합 동일
   - 태스크 3 **서버 배포: 2026-11-15** (커밋 3562d4a, Server Deploy 성공, 컨테이너 healthy, `/state`를 appuser 100:101이 쓸 수 있음 확인). `OCR_ARCHIVE_PATH`는 서버 `.env`에 없어 기본값 `/state/ocr-archive`를 쓴다
   - 첫 보관은 다음 정규 실행 2026-11-17(화) 07:00 KST. 그 뒤 `ssh fida-server ls /opt/fida/.fida-state/ocr-archive/`로 날짜 폴더 생성을 확인한다
   - 20거래일 뒤가 `03` 태스크 4 시작 시점이다. 화~토 실행 기준 2026-12-12(토)쯤이고, 미국 휴장일만큼 늦어진다. 날짜 폴더가 20개 이상인지로 판정한다
   - infra 이전 시 `/opt/fida/.fida-state/ocr-archive/`를 옮긴다(uid 100:101 소유)
3. `04` 태스크 7 (pre-apply 훅) — 완료 (2026-11-15, 커밋 d57e133, `--self-test`는 macOS·ubuntu 양쪽 통과) → infra 이전 → `04` 태스크 8
   - 태스크 8 중 bundle 계약 부분을 이전 전으로 당김 (2026-11-15, 브랜치 `infra-bundle`, main 미병합). `roles`·`images`·`caddy/fida.caddy` 추가, compose에서 caddy 삭제(`shared_net` + 전용 `browser_net`, mem_limit 1024m/2048m), `Caddyfile` 삭제, `server-deploy.yml` SSH 배포를 infra `repository_dispatch`로 교체, README 축소
   - **main 병합 = 컷오버.** 병합하면 구 SSH 배포가 사라지고 infra로 dispatch한다. 이전 당일 사용자 승인 뒤 병합한다. 그 전에 main에 커밋하면 구 SSH 배포가 fida-server에 그대로 나간다(paths 필터 없음)
   - 병합 전 준비: fida 레포 `vars.INFRA_APP_CLIENT_ID`·`secrets.INFRA_APP_PRIVATE_KEY` 등록 완료(2026-11-15). kista-infra bbeed69는 main에 push됨(rebase 후 5947ac7). 남은 것은 infra 세션 몫이다: `state/fida.yml`(roles 2개), `secrets/fida.env`(`FANDING_*` 포함), service-account.json 이동, ocr-archive(아직 없음, kista-server에 100:101 빈 디렉토리 생성), DNS 전환, 구 서버 fida 정지. 병합 시점은 infra 세션이 알린다
   - 첫 dispatch에서 확인: fida 커밋에 `deploy/production` status가 붙는지(kista-infra-dispatch App의 fida 설치·statuses 권한)
   - 이전 후 첫 정규 실행 **2026-11-17 확인 완료**: 07:00 31.4초 성공, KISTA 전송 완료, heartbeat 핑 완료, ocr-archive/2026-11-17 생성, `fida.kista-app.com/actuator/health` 200. 로컬 `infra-bundle` 브랜치는 이미 없음
   - 태스크 8 남은 것: (a) ~~`KISTA_URL`→`http://caddy:8080`~~ — 완료 (2026-11-17). kista-api `:8080` 리스너 배포 뒤 infra가 `secrets/fida.env`를 바꿨고(kista-infra 035e524), 2026-11-18·19 07:00 실행의 `KISTA 전송 완료` 로그로 실제 경로를 확인했다(kista-infra 8a507bf 기록). `.env.example`·`deploy/server/README.md` 반영 2026-12-12. (b) playwright 하드닝: 로컬 검증 결과 `cap_drop: ALL`+`no-new-privileges`는 Chromium 기동 OK(이미 `--no-sandbox`), `read_only: true`는 `/tmp`·`/home/node`를 tmpfs로 줘도 `chrome_crashpad_handler: --database is required`로 기동 실패. 2026-12-13 3d206d9(`cap_drop: [ALL]`, `no-new-privileges`, `read_only: true`, `/tmp` tmpfs만)를 main에 배포했으나 운영 arm64에서 puppeteer 기동이 같은 `chrome_crashpad_handler: --database is required`로 실패해 revert했다. 실행 인자에 `--disable-crashpad`·`--disable-crash-reporter`·`--disable-breakpad`가 이미 있어도 재현된다. amd64 대체 이미지 검증에서는 재현되지 않았으므로 다음 시도는 운영 arm64 이미지 실물로 `read_only`만 뺀 조합부터 검증한다. 헬스체크는 HTTP만 봐서 이 실패를 배포 게이트가 잡지 못했다. 적용은 사용자 결정. 2026-12-13 운영 서버에서 운영 이미지(17f883c, aarch64)로 일회용 컨테이너(`--network none`) 시험: (a) cap_drop+no-new-privileges OK, (b) +read_only+/tmp tmpfs는 운영과 같은 crashpad 오류로 실패, (c1) b+`HOME=/tmp` OK, (c2) b+`XDG_CONFIG_HOME=/tmp/.config`·`XDG_CACHE_HOME=/tmp/.cache` OK, (d) b+`/home/node` tmpfs(uid=1000) OK. 원인은 읽기 전용 HOME에서 Chromium이 설정 디렉터리를 못 만들어 crashpad DB 경로가 비는 것. 쓰기 경로가 /tmp 하나인 c2를 두 compose에 반영해 53e000e로 배포, 같은 날 `docker inspect`(ReadonlyRootfs·CapDrop·SecurityOpt·Tmpfs·XDG env)와 `docker exec` 기동 점검(LAUNCH_OK)으로 확인. 헬스체크 보강은 사용자 결정으로 '시작 시 1회 기동 셀프테스트' 채택: `scrape-server.js`가 시작할 때 Chromium을 한 번 띄워 보고 성공 전·실패 시 `/health` 503, healthcheck `start_period: 60s`. 기동 인자는 `playwright-server/browser.js`로 모아 스크래퍼와 공유. 매 헬스체크 기동(30초마다, 2048m 한도에서 07:00 스크래핑과 겹침)과 배포 직후 점검 단계(reconcile이 kista-infra에서 비동기라 이 저장소에서 게이트로 걸 수 없음)는 기각. c6fecb0 배포(2026-12-13) 뒤 운영에서 셀프테스트 성공 로그·`/health` 200·하드닝 설정 유지·fida healthy 확인. 시작 시 셀프테스트가 실패하면 재시작 전까지 unhealthy로 남는다(자동 재시도 없음, 사용자 결정)
4. ~~`04` 태스크 1~4·6~~ — 완료 (2026-11-15). 루트 `CLAUDE.md` 58줄, 환경변수 기준은 `.env.example`, 승인된 삭제 후보 삭제(`AGENTS.md` 유지), 메모리 3건 삭제
   - `04` 태스크 5: infra 이전이 1~2주 안이라 워크플로 수정은 건너뜀(reconcile.sh가 맡음). 2026-11-15 서버 수동 정리로 실행 중(67b8840)·직전(3562d4a) 이미지만 남기고 fida 태그 42개 삭제. `docker images | grep -c fida` = 4, 디스크 31G에서 8.2G로. 이전이 늦어지면 같은 정리를 다시 한다
5. ~~`03` 태스크 1~~ — 완료 (2026-11-15). 최근 게시글 5건 모두 본문 이미지 3장, `table` 0개, 텍스트는 전날 체결 요약뿐이라 DOM 대체 불가(`findings/05-post-format.md`)
6. ~~`03` 태스크 4~~ — 완료 (2026-12-13). 보관 이미지 21건(11-17~12-12) 재생 비교, 엇갈린 5건은 이미지로 확인. 현행 프롬프트 + `gemini-3.8-flash`가 21/21(현행 flash-lite 20/21) → 모델만 교체. 결과는 `findings/06-ocr-replay.md`, 도구는 `OcrReplayRunner`(둘 다 브랜치 `feat/ocr-replay`). `03` 태스크 5: 후보 `feat/ocr-row-only-schema`는 머지 안 함, 현행 프롬프트 유지(flash-lite에서 17/21, 3.8-flash에서는 현행과 차이 없음)
   - 2026-11-15 전제 확인: 구 서버 `/opt/fida/.fida-state/ocr-archive/` 없음, 날짜 폴더 0개. infra 이전 뒤에는 kista-server 쪽 보관 경로에서 센다

## 검토 이후 변경 (지침서 밖)

- 2026-11-26 `fix(ocr)` 9586916: Gemini가 매도가 블록 3행을 buy로 넣어 매수 3건으로 기록된 사고 대응. 위치 기반 `buy`/`sell`/`sell_rows`를 없애고 블록 헤더("매수가"/"매도가")와 물리 행을 받는 `order_tables`로 일원화했다. 매수·매도 표가 각 1개가 아니면 재요청하고 3회 실패 시 `OcrException`. 회귀 자료(`03` 태스크 4) 전에 프롬프트를 바꾼 사고 대응이라 `03` 태스크 5의 매수·매도 출처 단일화 일부가 먼저 들어갔다. 남은 직접 필드(`current_cycle_start`, `current_cycle_realized_pnl`, `holding_qty`, `cumulative_qty` 등)와 `responseSchema`는 그대로다. ocr-archive의 11-26 이전 원시 응답은 옛 프롬프트 기준이다
- 2026-11-26 `chore(deploy)` 91fca6e: 배포 금지 창을 화~토 06:55~07:40 KST로 축소(`deploy/hooks/pre-apply.sh`, `deploy/server/README.md`). `guides/04` 태스크 7 표의 06:50~07:45는 당시 값이다
- 2026-12-14~16 (사용자 작업, main 85110fb): Spring Boot 3.4.4 → 3.5.16 → 4.2.0(springdoc 3.3.0, Jackson 3), RestTemplate을 RestClient로 일원화. KISTA 전송 실패를 실행 실패로 전파해 07:20 재시도가 돌게 하고, 가격·수량을 못 읽은 행은 전송 전 차단, 409는 경고로 처리. OCR 결과 검증을 OCR 직후로 옮겨 시트·매매 알림·KISTA를 모두 막고, 실패 알림을 호출 최상위(스케줄러·HTTP 예외 핸들러) 한 곳으로 모음. 스크래퍼는 본문 이미지를 요소 스크린샷 대신 페이지가 받은 원본으로 확보(PNG 변환)하고 Node 26·puppeteer 26.2.0·Chrome for Testing 160으로 고정. kista-infra 배포 요청을 workflow_dispatch로 전환
- 2026-12-17 점검 문서(fida 코드 점검, main 85110fb 기준) 반영, 브랜치 `duet/chore/review-fixes-1217`(2026-12-18 main 병합):
  - 실행일(KST)보다 이른 게시글은 `StalePostException`으로 실패 → 07:20 재시도. 07:00에 새 글이 없으면 어제 글을 다시 처리하고 성공으로 끝나던 문제. 기준은 제목 날짜 ≥ 실행일, 토요일 실행은 다음 월요일 글(`findings/05` 게시글 5건의 제목 날짜로 추정, 휴장일 미확인). 제목 M/D의 연도는 실행일에 가장 가까운 해로 정함(2026-12-31 실행에 "1/4"가 그해 1월로 잡히던 문제)
  - 게시글 날짜는 제목 M/D → 스크래퍼 `postDate` 순으로 정하고, 둘 다 없으면 `ScraperException`으로 실패(오늘로 대신하면 지난 글 검사를 늘 통과). 스크래퍼는 날짜를 못 찾으면 UTC 오늘 대신 null을 보냄
  - dependabot(gradle·npm·docker·actions 주 1회) + 의존성 검사 워크플로(playwright-server npm audit). Gradle 검사(dependency review·그래프 제출)는 저장소 의존성 그래프가 꺼져 있어(API 403/404) 빼 둠 — 켜려면 Settings > Code security > Dependency graph
  - 스프링 컨텍스트 기동 테스트(`FidaApplicationContextTest`, 스케줄러 끔)
  - Dockerfile `exec java` + `-XX:+ExitOnOutOfMemoryError`
  - 운영 `KISTA_URL` 기본값 제거(변수가 없으면 기동 실패, 빈 값은 잡지 못함, local 프로필만 공개 주소 기본값)
  - 배포 워크플로: 문서만 바뀐 push 제외, concurrency, `packages: write`는 build job만, 외부 액션 SHA 고정
  - 시트 3줄 초과 시 기록 성공 뒤 경고 로그·텔레그램 경고(`NotifyPort.notifySheetWarning`, best-effort), 전송용 `Order`를 kista 어댑터(`KistaOrder`)로 이동, 낡은 주석·로컬 절대 경로 정리
  - 2026-12-18 리뷰 반영(로컬 세션 리뷰): main(Java 25) 병합, 지난 글 판정을 `ScrapedPost.requireNotOlderThan`으로 이동, `OcrArchive`가 `ClockConfig` Clock 사용, `KistaOrder`의 미사용 LOC·MOC 제거, dependabot이 JDK·Node 메이저 이미지는 올리지 않음, 액션 최신 메이저(SHA 고정)
