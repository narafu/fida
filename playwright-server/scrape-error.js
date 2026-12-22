// 스크래핑 실패의 원인 코드 — Java(SidecarFailure)가 이 코드로 실패 알림 요약을 고른다. 코드를 바꾸면 함께 고친다
const CODES = Object.freeze({
  BROWSER_LAUNCH_FAILED: 'BROWSER_LAUNCH_FAILED',
  LOGIN_FAILED: 'LOGIN_FAILED',
  POST_IMAGE_NOT_FOUND: 'POST_IMAGE_NOT_FOUND',
});

class ScrapeError extends Error {
  constructor(code, message) {
    super(message);
    this.name = 'ScrapeError';
    this.code = code;
  }
}

// 실패 출력 — ScrapeError가 아닌 오류의 code(ECONNREFUSED 등)는 우리 코드가 아니므로 싣지 않는다
const toFailure = (err) => ({
  success: false,
  code: err instanceof ScrapeError ? err.code : null,
  error: err.message,
});

// 자식 프로세스(scrape-fanding.js) 출력에서 원인 코드를 꺼낸다 — 타임아웃·비정상 종료로 출력이 없거나 잘렸으면 null
function failureCode(stdout) {
  try {
    return JSON.parse(stdout)?.code ?? null;
  } catch {
    return null;
  }
}

module.exports = { CODES, ScrapeError, toFailure, failureCode };
