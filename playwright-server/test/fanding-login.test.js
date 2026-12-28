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

// 로그인 버튼이 buttonChecks번째 확인까지 남아 있는 가짜 페이지 — 추가 대기 호출을 기록한다
const slowPage = (buttonChecks, waitFails = false) => {
  let checks = 0;
  const waits = [];
  return {
    waits,
    goto: async () => {}, click: async () => {}, waitForSelector: async () => {}, type: async () => {},
    $: async () => (++checks <= buttonChecks ? {} : null),
    waitForFunction: async (_fn, options) => {
      waits.push(options.timeout);
      if (waitFails) throw new Error('Waiting failed: 5ms exceeded');
    },
  };
};

test('login은 로그인 버튼이 바로 사라졌으면 더 기다리지 않는다', async () => {
  const page = slowPage(0);
  await login(page, credentials, 0, 5);
  assert.deepEqual(page.waits, []);
});

test('login은 로그인 버튼이 늦게 사라지면 더 기다린 뒤 성공한다', async () => {
  const page = slowPage(1);
  await login(page, credentials, 0, 5);
  assert.deepEqual(page.waits, [5]);
});

test('login은 더 기다려도 로그인 버튼이 남으면 같은 LOGIN_FAILED로 실패한다', async () => {
  const page = slowPage(Infinity, true);
  await assert.rejects(login(page, credentials, 0, 5), { code: 'LOGIN_FAILED' });
  assert.deepEqual(page.waits, [5]);
});
