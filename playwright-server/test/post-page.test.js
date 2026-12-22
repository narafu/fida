const test = require('node:test');
const assert = require('node:assert/strict');
const { parsePostDate, findBodyImages } = require('../post-page');

test('parsePostDate는 구분자와 자릿수가 달라도 YYYY-MM-DD로 맞춘다', () => {
  assert.equal(parsePostDate('2026-12-23T07:00:00+09:00'), '2026-12-23');
  assert.equal(parsePostDate('2026.1.5'), '2026-01-05');
  assert.equal(parsePostDate('작성일 2026/12/3'), '2026-12-03');
});

test('parsePostDate는 날짜를 못 찾으면 오늘로 채우지 않고 null을 돌려준다', () => {
  for (const raw of [null, '', '3시간 전', '12/23']) assert.equal(parsePostDate(raw), null);
});

test('findBodyImages는 fd-editor-image를 먼저 쓴다', async () => {
  const page = { $$: async () => ['a', 'b'], $: async () => assert.fail('컨테이너를 찾지 않아야 한다') };
  assert.deepEqual(await findBodyImages(page), ['a', 'b']);
});

test('findBodyImages는 fd-editor-image가 없으면 본문 컨테이너의 img를 쓴다', async () => {
  const page = { $$: async () => [], $: async () => ({ $$: async () => ['c'] }) };
  assert.deepEqual(await findBodyImages(page), ['c']);
});

test('findBodyImages는 이미지가 없으면 POST_IMAGE_NOT_FOUND로 실패한다', async () => {
  const expected = { code: 'POST_IMAGE_NOT_FOUND', message: '게시글 본문에서 이미지를 찾을 수 없습니다.' };
  await assert.rejects(findBodyImages({ $$: async () => [], $: async () => null }), expected);
  await assert.rejects(findBodyImages({ $$: async () => [], $: async () => ({ $$: async () => [] }) }), expected);
});
