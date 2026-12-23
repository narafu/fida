# 리팩토링 6단계: 배포·보안·편의성 계획

**Spec:** `docs/superpowers/specs/2026-12-22-modular-refactoring-design.md`의 6단계. 보안 범위는 2026-12-23에 사용자와 정했다.

## 지킬 것

- 07:00 정규 실행, `docker exec` 수동 실행, 외부 헬스체크(`/actuator/health`)는 그대로 동작한다.
- 새 비밀값을 만들지 않는다. kista-infra는 고치지 않는다.

## 작업

- [x] 1. 접근 제어: 주문 트리거는 같은 컨테이너(loopback)에서만, API 문서와 metrics는 `local` 프로필에서만
- [x] 2. 컨테이너: fida도 playwright-server와 같은 권한 제한, 각 프로세스에 필요한 비밀값만 전달
- [x] 3. 공급망: 기본 이미지 digest 고정(Dependabot이 갱신), 워크플로 권한 명시
- [x] 4. 로컬 실행: `bash gradlew bootRun` 한 줄. `local` 프로필 기본, `.env` 읽기, 로컬 사이드카 주소, 스케줄러 꺼짐, KISTA 주소 직접 지정
- [x] 5. 수동 재실행 스크립트 `scripts/rerun.sh`, 두 워크플로의 테스트 단계를 `verify.yml`로 통합, 루트 `README.md`, 문서 정리
- [x] 6. 실제 이미지를 운영과 같은 제한으로 띄워 확인, 전체 검사, 리뷰 1회, 로컬 main 병합
