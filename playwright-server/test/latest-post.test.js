const test = require('node:test');
const assert = require('node:assert/strict');
const { latestPostUrl, findLatestPostUrl } = require('../latest-post');

test('latestPostUrl은 목록 순서와 무관하게 번호가 가장 큰 글을 고른다', () => {
  assert.equal(latestPostUrl([{ iPostNo: '9' }, { iPostNo: 101 }, { iPostNo: '20' }]),
    'https://fanding.kr/@laofus/post/101/');
});

test('latestPostUrl은 번호가 아닌 값을 건너뛰고, 남는 글이 없으면 null이다', () => {
  assert.equal(latestPostUrl([{ iPostNo: 'x' }, {}, { iPostNo: 7 }]), 'https://fanding.kr/@laofus/post/7/');
  assert.equal(latestPostUrl([{ iPostNo: 'x' }]), null);
  assert.equal(latestPostUrl([]), null);
});

test('findLatestPostUrl은 글이 없으면 실패한다', async () => {
  await assert.rejects(findLatestPostUrl({ evaluate: async () => [] }, () => {}), /최신 게시글을 찾을 수 없습니다/);
});
