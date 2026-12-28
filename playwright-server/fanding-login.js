// fanding.kr 로그인
const { setTimeout: sleep } = require('node:timers/promises');
const { CODES, ScrapeError } = require('./scrape-error');
const { waitQuietly } = require('./page-wait');

const LOGIN_BUTTON = 'button.side-nav__login'; // 로그아웃 상태에서만 보인다
const EMAIL_INPUT = 'input.fd-text-input__core[type="email"]';
const PASSWORD_INPUT = 'input.fd-text-input__core[type="password"]';
const SUBMIT_BUTTON = 'button[type="submit"].v-button';
const LOGIN_SETTLE_MS = 3000; // 제출 뒤 화면이 바뀌기를 기다리는 시간
const LOGIN_EXTRA_WAIT_MS = 10000; // 그래도 로그인 버튼이 남아 있으면 사라지기를 더 기다리는 한도 — 느린 날 대비

async function login(page, { email, password }, settleMs = LOGIN_SETTLE_MS, extraWaitMs = LOGIN_EXTRA_WAIT_MS) {
  await page.goto('https://fanding.kr', { waitUntil: 'networkidle2' });
  await page.click(LOGIN_BUTTON);
  await page.waitForSelector(EMAIL_INPUT);
  await page.type(EMAIL_INPUT, email);
  await page.type(PASSWORD_INPUT, password);
  await page.click(SUBMIT_BUTTON);
  await sleep(settleMs);

  // 화면 전환이 늦은 날은 버튼이 아직 남아 있다 — 사라질 때까지 조금 더 기다린 뒤 판정한다
  if (extraWaitMs > 0 && await page.$(LOGIN_BUTTON)) {
    await waitQuietly(() => page.waitForFunction(
      (selector) => !document.querySelector(selector), { timeout: extraWaitMs }, LOGIN_BUTTON));
  }

  // 로그인 버튼이 남아 있으면 로그인되지 않은 것
  if (await page.$(LOGIN_BUTTON)) {
    throw new ScrapeError(CODES.LOGIN_FAILED, '로그인 실패: 자격증명을 확인하세요.');
  }
}

module.exports = { login };
