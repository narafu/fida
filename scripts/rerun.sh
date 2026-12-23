#!/usr/bin/env bash
# 운영 fida의 전체 파이프라인을 수동으로 한 번 실행한다(스크래핑 → OCR → 텔레그램 매매 알림 → KISTA 전송)
# 사용: scripts/rerun.sh        접속 대상은 SSH 별칭 kista-server, FIDA_HOST로 바꿀 수 있다
set -euo pipefail

HOST="${FIDA_HOST:-kista-server}"

echo "${HOST}의 fida를 실행합니다. 매매 알림이 다시 가고, KISTA에는 오늘 값이 아직 없을 때만 저장됩니다."
read -r -p "실행할까요? [y/N] " answer
[[ "$answer" =~ ^[yY]$ ]] || { echo "취소했습니다."; exit 0; }

started_at=$(ssh "$HOST" date -u +%Y-%m-%dT%H:%M:%SZ) # 내 컴퓨터와 서버의 시계가 달라도 로그가 빠지지 않게 서버 시각을 쓴다
status=0
# 주문 API는 컨테이너 안에서 부른 요청만 받는다
ssh "$HOST" "docker exec fida wget -qO- --post-data= http://localhost:7070/api/fida/orders" || status=$?

echo "--- 이번 실행의 로그"
ssh "$HOST" "docker logs --since '$started_at' fida 2>&1 | grep -E 'service\.Trading|WARN|ERROR|Exception:|Caused by'" || true

if [ "$status" -eq 0 ]; then
  echo "성공했습니다."
elif [ "$status" -eq 255 ]; then
  echo "SSH 연결이 끊겨 결과를 알 수 없습니다. 서버에서는 계속 실행 중일 수 있으니 다시 실행하기 전에 텔레그램을 확인하세요." >&2
else
  echo "실패했습니다(위 응답 코드 참고: 409는 다른 실행이 진행 중, 422는 OCR 검증 실패, 503은 외부 서비스 오류)." >&2
fi
exit "$status"
