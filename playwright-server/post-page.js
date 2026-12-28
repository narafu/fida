// 게시글 페이지에서 제목·날짜·본문 이미지를 읽는다
const { setTimeout: sleep } = require('node:timers/promises');
const { trackImageResponses, readOriginalImages } = require('./post-images');
const { CODES, ScrapeError } = require('./scrape-error');
const { waitQuietly } = require('./page-wait');

const POST_SETTLE_MS = 1000; // 네트워크가 잠잠해진 뒤 본문 렌더링을 기다리는 시간
const BODY_IMAGE_EXTRA_WAIT_MS = 10000; // 본문 이미지가 아직 없을 때 나타나기를, 이어서 네트워크가 조용해지기를 각각 더 기다리는 한도
const NETWORK_IDLE_MS = 1000; // 이만큼 요청이 없으면 조용해진 것으로 본다
// findBodyImages가 찾는 두 위치 — 어느 쪽이든 나타나면 다시 찾는다
const BODY_IMAGE_SELECTOR = 'img.fd-editor-image, .tiptap.ProseMirror img, .fd-editor__content img';

async function readPost(browser, page, url, log) {
  log('STEP 4: 게시글 접속');
  // 게시글 이동 전에 등록해야 본문 이미지 응답을 놓치지 않는다
  const imageResponses = await trackImageResponses(page);
  await page.goto(url, { waitUntil: 'networkidle2' });
  await sleep(POST_SETTLE_MS);

  const postTitle = await readTitle(page);
  const postDate = parsePostDate(await readRawDate(page));
  log(`STEP 4: 제목="${postTitle}", 날짜=${postDate}`);

  const imgHandles = await findBodyImagesPatiently(page, log);
  log(`STEP 4: 이미지 ${imgHandles.length}개 발견`);

  // 요소 스크린샷 대신 페이지가 받은 원본 응답을 쓴다 — 고정 헤더·팝업 겹침, 레이아웃 변화와 무관 (post-images.js)
  log('STEP 5: 이미지 원본 확보 시작');
  const images = await readOriginalImages(browser, page, imgHandles, imageResponses, log);
  log(`STEP 5: 원본 ${images.length}개 완료`);

  return { postTitle, postDate, postUrl: url, images };
}

const readTitle = (page) => page.evaluate(() => {
  const h1 = document.querySelector('h1');
  if (h1 && h1.textContent.trim()) return h1.textContent.trim();
  return document.title || '';
});

const readRawDate = (page) => page.evaluate(() => {
  const dateEl = document.querySelector('time, [class*="date"], [class*="Date"]');
  return dateEl && (dateEl.getAttribute('datetime') || dateEl.textContent.trim());
});

// 날짜 문자열 → YYYY-MM-DD, 못 찾으면 null (Java는 제목 날짜를 먼저 보고, 둘 다 없으면 실패 처리)
// 오늘 날짜로 채우지 않는다: 지난 글이 오늘 글로 처리될 수 있고, UTC라 07:00 KST에는 전날이 된다
function parsePostDate(raw) {
  const match = raw?.match(/(\d{4})[.\-\/](\d{1,2})[.\-\/](\d{1,2})/);
  if (!match) return null;
  const [, year, month, day] = match;
  return `${year}-${month.padStart(2, '0')}-${day.padStart(2, '0')}`;
}

// 본문 이미지 요소 — fd-editor-image 우선, 없으면 ProseMirror 컨테이너 안의 img
async function findBodyImages(page) {
  let imgs = await page.$$('img.fd-editor-image');
  if (imgs.length === 0) {
    const editor = await page.$('.tiptap.ProseMirror, .fd-editor__content');
    imgs = editor ? await editor.$$('img') : [];
  }
  if (imgs.length === 0) {
    throw new ScrapeError(CODES.POST_IMAGE_NOT_FOUND, '게시글 본문에서 이미지를 찾을 수 없습니다.');
  }
  return imgs;
}

// 본문이 늦게 그려진 날 — 이미지가 없으면 나타나기를, 이어서 늦게 붙는 이미지까지 받도록 네트워크가 조용해지기를 기다린 뒤 다시 찾는다
// 그래도 없으면 findBodyImages가 POST_IMAGE_NOT_FOUND로 실패한다
async function findBodyImagesPatiently(page, log = () => {}, extraWaitMs = BODY_IMAGE_EXTRA_WAIT_MS) {
  try {
    return await findBodyImages(page);
  } catch (e) {
    if (e.code !== CODES.POST_IMAGE_NOT_FOUND || extraWaitMs <= 0) throw e;
  }
  log(`STEP 4: 본문 이미지가 아직 없어 최대 ${extraWaitMs * 2}ms 더 기다림`);
  await waitQuietly(() => page.waitForSelector(BODY_IMAGE_SELECTOR, { timeout: extraWaitMs }));
  await waitQuietly(() => page.waitForNetworkIdle({ idleTime: NETWORK_IDLE_MS, timeout: extraWaitMs }));
  return findBodyImages(page);
}

module.exports = { readPost, parsePostDate, findBodyImages, findBodyImagesPatiently }; // readPost 외에는 단위 테스트용
