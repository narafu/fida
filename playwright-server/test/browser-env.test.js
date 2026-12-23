const test = require('node:test');
const assert = require('node:assert/strict');
const { browserEnv } = require('../browser-env');

test('browserEnv는 Fanding 계정을 빼고 나머지를 그대로 넘긴다', () => {
  const env = { PATH: '/bin', XDG_CONFIG_HOME: '/tmp/.config', FANDING_EMAIL: 'user@example.com', FANDING_PASSWORD: 'secret' };
  assert.deepEqual(browserEnv(env), { PATH: '/bin', XDG_CONFIG_HOME: '/tmp/.config' });
  assert.equal(env.FANDING_PASSWORD, 'secret'); // 로그인에 쓰는 원본은 바꾸지 않는다
});
