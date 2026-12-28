// 느린 날을 위한 추가 대기 — 끝나지 않아도 던지지 않고, 이어지는 원래 판정이 성공·실패를 정한다

// 대기가 시간 초과·페이지 오류로 끝나도 삼킨다 — 원래 오류 코드(LOGIN_FAILED 등)가 그대로 남게 한다
async function waitQuietly(waitFn) {
  try {
    await waitFn();
    return true;
  } catch {
    return false;
  }
}

module.exports = { waitQuietly };
