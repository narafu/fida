# fida

Fanding 게시글의 매매표 이미지를 읽어 텔레그램(설정하면 예비 Discord 웹훅에도)으로 알리고 KISTA로 주문을 보내는 서비스다. 화~토 07:00 KST에 실행하고, 실패하면 07:20에 한 번 더 시도한다.

```text
게시글 스크래핑 → 지난 글 검사 → OCR(Gemini) → 결과 검증 → 텔레그램(+예비 웹훅) 매매 알림 → KISTA 전송
```

| 구성 | 역할 |
|---|---|
| `src/` | Java 25 + Spring Boot 4 애플리케이션 (포트 7070) |
| `playwright-server/` | 게시글을 읽는 Node.js 사이드카 (포트 3000) |
| `deploy/` | 운영 서버 배포 설정 |
| `scripts/rerun.sh` | 운영 수동 재실행 |

## 로컬에서 실행하기

JDK 25와 Node 26이 필요하다.

1. `.env.example`을 `.env`로 복사하고 값을 채운다. **실행하면 `.env`에 적은 텔레그램과 KISTA로 실제 전송된다.** 값은 `KEY=값` 형식으로, 따옴표 없이 적는다. `FANDING_PASSWORD`에 `#`이 있을 때만 큰따옴표로 감싼다.
2. 사이드카를 띄운다.
   ```bash
   cd playwright-server
   npm ci && npx puppeteer browsers install chrome   # 처음 한 번
   node --env-file=../.env scrape-server.js
   ```
3. 다른 터미널에서 애플리케이션을 띄운다. 로컬에서는 07:00 자동 실행이 꺼져 있다.
   ```bash
   bash gradlew bootRun
   ```
4. 한 번 실행한다.
   ```bash
   curl -X POST http://localhost:7070/api/fida/orders
   ```

API 문서는 로컬에서만 http://localhost:7070/swagger-ui.html 로 볼 수 있다.

## 테스트

```bash
bash gradlew check                  # Java 테스트, 아키텍처 규칙, 형식 검사
(cd playwright-server && npm test)  # 사이드카 단위 테스트
```

## 더 읽을 것

- 코드 규약과 구조: [CLAUDE.md](CLAUDE.md)
- 어댑터와 OCR 보정 규칙: [src/main/java/com/fida/adapter/CLAUDE.md](src/main/java/com/fida/adapter/CLAUDE.md)
- 배포와 서버 운영: [deploy/server/README.md](deploy/server/README.md)

`main`에 push하면 운영에 배포된다(문서만 바뀐 push는 제외). 화~토 06:55~07:45 KST에는 배포가 막힌다.
