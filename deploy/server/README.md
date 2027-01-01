# fida server deployment (kista-server)

`fida`는 kista-server(OCI)에서 kista-infra의 `reconcile.sh`로 배포된다. 리버스 프록시·TLS는 kista-infra Caddy가 맡고, fida는 `shared_net`으로만 붙는다. 이 디렉토리는 infra가 읽는 배포 bundle이다.

| 파일 | 역할 |
|---|---|
| `docker-compose.yml` | 서비스 정의. `-p fida --project-directory /opt/fida`로 실행된다 |
| `roles` | 적용 순서. `playwright-server` → `fida` |
| `images` | role별 이미지 repo |
| `caddy/fida.caddy` | 도메인 라우팅. `/actuator/health`만 공개, 나머지 404 |

배포 금지 창(화~토 06:55~07:45 KST)은 kista-infra `deploy/app-policy`의 fida `deploy_window` 줄이 정하고 infra가 배포 직전에 검사한다. 07:00 스케줄이나 07:20 재시도 시각·소요가 바뀌면 그 줄도 함께 고친다. 끝 07:45는 07:20 재시도가 앞 실행을 기다리는 최대 5분(`TradingRunService.RETRY_WAIT`)과 최악 소요 약 15분(스크래핑 180초 + Gemini 3회×120초 + 재시도 대기 2회×60초 + KISTA·텔레그램 각 120초)에 여유 5분을 더한 값이다. 예비 웹훅(`ALERT_WEBHOOK_URL`)을 켜면 알림마다 최대 20초(연결 10초 + 읽기 10초)가 더해진다 — KISTA 전송 전 알림(OCR 경고, 매매 알림)이 최대 두 번이라 전송은 최대 40초 늦어진다. 전송 뒤 알림까지 더해도 여유 5분 안이다.

네트워크: fida는 `shared_net`(Caddy)과 `browser_net`(playwright 전용), playwright-server는 `browser_net`만. 둘 다 `data_net`(postgres/redis)에는 들어가지 않는다.

## 서버 레이아웃

```text
/opt/fida/
├── .env                              ← kista-infra가 렌더링 (직접 편집 금지)
├── releases/<id>/, current           ← kista-infra가 bundle 업로드
└── .fida-state/                      ← 컨테이너 상태 볼륨 (ocr-archive/)
```

## .env 내용

`/opt/fida/.env`는 kista-infra `secrets/fida.env`(sops)가 배포마다 렌더링한다. 서버에서 직접 편집하지 말고 infra 레포에서 바꾼다. compose가 `FANDING_EMAIL`·`FANDING_PASSWORD`를 이 파일에서 보간해 playwright-server에 넘긴다.

`.env` 반영 후 각 줄이 개행으로 분리됐는지 `cat -A /opt/fida/.env`로 확인할 것 — 붙여넣기 방식에 따라 개행이 누락되면 두 변수가 한 줄로 합쳐져(예: `INTERNAL_API_TOKEN=...KISTA_URL=...`) 뒤 변수가 통째로 앞 변수 값에 흡수된다. 흡수된 변수가 기본값 없는 필수값(`KISTA_URL`, `GEMINI_API_KEY` 등)이면 기동이 실패하고, 기본값이 있는 변수(`HEARTBEAT_URL`, `FIDA_SCHEDULER_ENABLED` 등)는 에러 없이 기본값으로 폴백해 발견이 어렵다. `KISTA_URL`은 2026-12-17부터 기본값이 없다(전에는 공개 주소로 조용히 폴백)

```dotenv
GEMINI_API_KEY=

FANDING_EMAIL=
FANDING_PASSWORD=

TELEGRAM_BOT_TOKEN=
TELEGRAM_CHAT_ID=
ALERT_WEBHOOK_URL=             # 선택 — 예비 알림 Discord 웹훅. 비어 있으면 텔레그램만
INTERNAL_API_TOKEN=

KISTA_URL=http://caddy:8080   # kista-infra Caddy 내부 리스너 (2026-11-17 전환, shared_net 경유)

HEARTBEAT_URL=   # healthchecks.io dead-man's switch (미설정 시 핑 생략)

FIDA_SCHEDULER_ENABLED=true      # 기본값이라 생략 가능이지만 명시 권장
```

healthchecks.io 체크: slug `fida-scheduler`, schedule `0 7 * * 2-6`(tz `Asia/Seoul`), grace 1시간. 성공한 스케줄 실행 직후에만 핑한다.

`fida` 컨테이너는 non-root(`appuser`, Alpine `adduser -S`가 부여하는 UID/GID — 통상 100:101이나 고정 보장은 없음)로 실행된다. `docker exec fida id`로 확인한다(예: uid=100(appuser) gid=101(appgroup)).

`.fida-state/`(OCR 보관함 `ocr-archive/`)는 컨테이너 내부 UID/GID로 소유권을 맞춰야 한다 — `mkdir -p`로 생성 시 기본 소유자(root 또는 배포 계정)가 appuser와 달라 쓰기 실패 시 예외를 삼키고 조용히 무시되므로(2026-08 사례: 소유권 불일치로 당시 Gemini quota 상태 파일이 3주간 매번 리셋됨) 최초 배포 시 반드시 확인:
```bash
sudo mkdir -p /opt/fida/.fida-state
sudo chown -R 100:101 /opt/fida/.fida-state
```

## 배포 흐름

1. `main` push → 테스트
2. arm64 이미지 2개(`fida`, `fida-playwright-server`) 빌드 → GHCR push (SHA 태그)
3. kista-infra `reconcile.yml`에 `workflow_dispatch`(ref main, inputs `app`·`config`·`roles`·`sha`, `force=false` 고정) — `roles=playwright-server=<sha> fida=<sha>`. 토큰은 GitHub App `kista-infra-dispatch`의 Actions 쓰기 권한만 받는다(Contents 쓰기는 infra main push = 무승인 배포까지 열어 쓰지 않는다)
4. infra reconcile.yml: 배포 전 검사(배포 금지 창) → bundle 업로드 → `reconcile.sh fida <id>` (role별 stop-first 교체·헬스 게이트, 실패 시 이전 release로 자동 롤백) → Caddy 스니펫 설치·reload
5. 결과는 이 레포 커밋의 status `deploy/production`

긴급 배포(배포 전 검사 생략)는 kista-infra Actions에서 `Reconcile App`을 직접 실행한다 — `app=fida`, `force=true`, `config`·`roles`(`playwright-server=<sha> fida=<sha>`)에 목표 SHA. 비우면 state를 유지해 "변경 없음"으로 끝난다. 이 레포 `Server Deploy`에는 force 입력이 없다(App 토큰의 force는 infra가 거부한다).

## 수동 트리거

내 컴퓨터에서 `scripts/rerun.sh`를 실행한다. 확인을 받은 뒤 서버의 fida 컨테이너 안에서 전체 파이프라인을 한 번 돌리고, 이번 실행의 로그를 보여 준다. 접속 대상은 SSH 별칭 `kista-server`이고 `FIDA_HOST`로 바꿀 수 있다. 서버에서 직접 부를 때는 다음과 같다:

```bash
docker exec fida wget -qO- --post-data= http://localhost:7070/api/fida/orders
```

- 주문 API는 fida 컨테이너 안에서 부른 요청만 받는다. 다른 컨테이너나 SSH 터널로 부르면 403이다
- 다른 실행이 진행 중이면 409로 거절된다. 먼저 시작한 실행의 결과를 텔레그램(또는 예비 웹훅 채널)에서 확인한다
- Caddy는 `/actuator/health`만 외부에 공개한다. API 문서(swagger)와 metrics는 운영에서 꺼져 있고 로컬 실행(`local` 프로필)에서만 열린다

## 롤백

자동 롤백은 reconcile.sh가 한다. 특정 이전 커밋으로 되돌리려면 kista-infra Actions `Reconcile App`을 수동 실행한다(app `fida`, config·roles에 이전 SHA. roles 형식은 `playwright-server=<sha> fida=<sha>`).
