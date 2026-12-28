const test = require('node:test');
const assert = require('node:assert/strict');
const { waitQuietly } = require('../page-wait');

test('waitQuietly는 대기가 끝나면 true를 돌려준다', async () => {
  assert.equal(await waitQuietly(async () => {}), true);
});

test('waitQuietly는 대기가 실패해도 던지지 않고 false를 돌려준다', async () => {
  assert.equal(await waitQuietly(async () => { throw new Error('timeout'); }), false);
  assert.equal(await waitQuietly(() => { throw new TypeError('not a function'); }), false);
});
