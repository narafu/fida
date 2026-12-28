// post-images.js의 순수 함수 단위 테스트 — 브라우저 없이 node --test로 돈다 (npm ci 불필요)
const test = require('node:test');
const assert = require('node:assert/strict');
const { readOriginalImages, verify, withoutHash } = require('../post-images');

const meta = { naturalWidth: 610, naturalHeight: 802, shownWidth: 610, shownHeight: 802 };
const png = (width, height) => ({ width, height });

test('withoutHash는 URL의 #fragment를 지운다', () => {
  assert.equal(withoutHash('https://cdn.example.com/a.png#x'), 'https://cdn.example.com/a.png');
  assert.equal(withoutHash('https://cdn.example.com/a.png?w=1'), 'https://cdn.example.com/a.png?w=1');
});

test('withoutHash는 해석할 수 없는 값을 던지지 않고 그대로 돌려준다', () => {
  assert.equal(withoutHash('not a url'), 'not a url');
});

test('verify는 화면 img 원본 크기와 같으면 통과한다', () => {
  assert.doesNotThrow(() => verify('3번째 이미지', png(610, 802), meta, () => {}));
});

test('verify는 받은 원본 크기가 화면 img와 다르면 실패한다 (엉뚱한 응답)', () => {
  assert.throws(() => verify('3번째 이미지', png(300, 400), meta, () => {}), /크기 불일치/);
});

test('verify는 화면 표시 크기보다 작으면 실패한다 (썸네일)', () => {
  const small = { naturalWidth: 300, naturalHeight: 400, shownWidth: 610, shownHeight: 802 };
  assert.throws(() => verify('3번째 이미지', png(300, 400), small, () => {}), /해상도 부족/);
});

test('verify는 업로드 원본 크기와만 다르면 경고 로그만 남긴다', () => {
  const logs = [];
  const withUpload = { ...meta, uploadWidth: 1220, uploadHeight: 1604 };
  assert.doesNotThrow(() => verify('3번째 이미지', png(610, 802), withUpload, (m) => logs.push(m)));
  assert.equal(logs.length, 1);
  assert.match(logs[0], /업로드 원본\(1220x1604\)/);
});

test('readOriginalImages는 이미지마다 PNG와 함께 가로·세로 크기를 돌려준다', async () => {
  const src = 'https://cdn.example.com/table.webp';
  const handle = { evaluate: async () => ({ src, naturalWidth: 610, naturalHeight: 802, shownWidth: 610, shownHeight: 802 }) };
  const page = { waitForFunction: async () => {} };
  const blank = { evaluate: async () => ({ base64: 'UE5H', width: 610, height: 802 }), close: async () => {} };
  const browser = { newPage: async () => blank };
  const responses = new Map([[src, { ok: () => true, status: () => 200, content: async () => new Uint8Array([1, 2]) }]]);

  const images = await readOriginalImages(browser, page, [handle], responses);

  assert.deepEqual(images, [{ base64: 'UE5H', mimeType: 'image/png', width: 610, height: 802 }]);
});
