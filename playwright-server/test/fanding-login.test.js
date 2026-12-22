const test = require('node:test');
const assert = require('node:assert/strict');
const { login } = require('../fanding-login');

// 호출을 기록하는 가짜 페이지 — loggedIn이면 로그인 버튼이 사라진 상태
const fakePage = (loggedIn) => {
  const calls = [];
  const record = (name) => async (...args) => { calls.push([name, ...args]); };
  return {
    calls,
    goto: record('goto'), click: record('click'), waitForSelector: record('wait'), type: record('type'),
    $: async () => (loggedIn ? null : {}),
  };
};

const credentials = { email: 'user@example.com', password: 'secret' };

test('login은 이메일과 비밀번호를 입력하고 제출한다', async () => {
  const page = fakePage(true);
  await login(page, credentials, 0);
  assert.deepEqual(page.calls.map(([name]) => name), ['goto', 'click', 'wait', 'type', 'type', 'click']);
  assert.deepEqual(page.calls.filter(([name]) => name === 'type').map(([, , value]) => value), ['user@example.com', 'secret']);
});

test('login은 로그인 버튼이 남아 있으면 LOGIN_FAILED로 실패한다', async () => {
  await assert.rejects(login(fakePage(false), credentials, 0),
    { code: 'LOGIN_FAILED', message: '로그인 실패: 자격증명을 확인하세요.' });
});
