const test = require('node:test');
const assert = require('node:assert/strict');
const { CODES, ScrapeError, toFailure, failureCode } = require('../scrape-error');

test('toFailure는 ScrapeError의 코드를 싣는다', () => {
  assert.deepEqual(toFailure(new ScrapeError(CODES.LOGIN_FAILED, '로그인 실패')),
    { success: false, code: 'LOGIN_FAILED', error: '로그인 실패' });
});

test('toFailure는 분류하지 않은 오류의 코드를 null로 둔다', () => {
  // Node 시스템 오류도 code를 가진다 — 사이드카 오류 코드로 내보내지 않는다
  const systemError = Object.assign(new Error('refused'), { code: 'ECONNREFUSED' });
  assert.deepEqual(toFailure(systemError), { success: false, code: null, error: 'refused' });
});

test('failureCode는 자식 출력 JSON에서 코드를 꺼낸다', () => {
  assert.equal(failureCode('{"success":false,"code":"LOGIN_FAILED","error":"x"}\n'), 'LOGIN_FAILED');
});

test('failureCode는 코드가 없거나 JSON이 아니면 null을 돌려준다', () => {
  for (const stdout of ['', undefined, 'null', '{"success":fal', '{"success":false,"error":"x"}']) {
    assert.equal(failureCode(stdout), null);
  }
});
