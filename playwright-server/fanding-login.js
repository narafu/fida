// fanding.kr 로그인
const { setTimeout: sleep } = require('node:timers/promises');
const { CODES, ScrapeError } = require('./scrape-error');

const LOGIN_BUTTON = 'button.side-nav__login'; // 로그아웃 상태에서만 보인다
const EMAIL_INPUT = 'input.fd-text-input__core[type="email"]';
const PASSWORD_INPUT = 'input.fd-text-input__core[type="password"]';
const SUBMIT_BUTTON = 'button[type="submit"].v-button';
const LOGIN_SETTLE_MS = 3000; // 제출 뒤 화면이 바뀌기를 기다리는 시간

async function login(page, { email, password }, settleMs = LOGIN_SETTLE_MS) {
  await page.goto('https://fanding.kr', { waitUntil: 'networkidle2' });
  await page.click(LOGIN_BUTTON);
  await page.waitForSelector(EMAIL_INPUT);
  await page.type(EMAIL_INPUT, email);
  await page.type(PASSWORD_INPUT, password);
  await page.click(SUBMIT_BUTTON);
  await sleep(settleMs);

  // 로그인 버튼이 남아 있으면 로그인되지 않은 것
  if (await page.$(LOGIN_BUTTON)) {
    throw new ScrapeError(CODES.LOGIN_FAILED, '로그인 실패: 자격증명을 확인하세요.');
  }
}

module.exports = { login };
