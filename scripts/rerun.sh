#!/usr/bin/env bash
# 운영 fida의 전체 파이프라인을 수동으로 한 번 실행한다(스크래핑 → OCR → 텔레그램 매매 알림 → KISTA 전송)
# 사용: scripts/rerun.sh        접속 대상은 SSH 별칭 kista-server, FIDA_HOST로 바꿀 수 있다
set -euo pipefail

HOST="${FIDA_HOST:-kista-server}"

echo "${HOST}의 fida를 실행합니다. 매매 알림이 다시 가고, KISTA에는 오늘 값이 아직 없을 때만 저장됩니다."
read -r -p "실행할까요? [y/N] " answer
[[ "$answer" =~ ^[yY]$ ]] || { echo "취소했습니다."; exit 0; }

started_at=$(date -u +%Y-%m-%dT%H:%M:%SZ)
status=0
# 주문 API는 컨테이너 안에서 부른 요청만 받는다
ssh "$HOST" "docker exec fida wget -qO- --post-data= http://localhost:7070/api/fida/orders" || status=$?

echo "--- 이번 실행의 로그"
ssh "$HOST" "docker logs --since '$started_at' fida 2>&1 | grep -E 'service\.Trading|WARN|ERROR'" || true

if [ "$status" -eq 0 ]; then
  echo "성공했습니다."
else
  echo "실패했습니다(위 응답 코드 참고: 409는 다른 실행이 진행 중, 422는 OCR 검증 실패, 503은 외부 서비스 오류)." >&2
fi
exit "$status"
