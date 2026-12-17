#!/usr/bin/env node
// scrape-fanding.js
// fanding.kr에서 라오어 Privacy 시리즈 최신글의 본문 이미지를 원본 바이트로 추출합니다(PNG로 변환).
// FIDA playwright-server(scrape-server.js)에서 execFile로 호출하며, 결과를 JSON으로 stdout 출력합니다.
//
// 환경변수:
//   FANDING_EMAIL    - 로그인 이메일
//   FANDING_PASSWORD - 로그인 비밀번호
//
// 출력 JSON:
//   { success: true, postTitle, postDate: "YYYY-MM-DD" 또는 null(페이지에서 못 찾음), postUrl, images: [{ base64, mimeType }] }
//   { success: false, error }

const { launchBrowser } = require('./browser');
const { trackImageResponses, readOriginalImages } = require('./post-images');

const EMAIL = process.env.FANDING_EMAIL;
const PASSWORD = process.env.FANDING_PASSWORD;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const log = (msg) => console.error(`[scraper ${new Date().toISOString()}] ${msg}`);

if (!EMAIL || !PASSWORD) {
  console.log(JSON.stringify({ success: false, error: 'FANDING_EMAIL or FANDING_PASSWORD not set' }));
  process.exit(1);
}

(async () => {
  let browser;
  try {
    log('브라우저 시작');
    browser = await launchBrowser();
    log('브라우저 시작 완료');
    const page = await browser.newPage();
    await page.setViewport({ width: 1280, height: 800 });

    // ── STEP 1: 로그인 ──────────────────────────────────────────────
    log('STEP 1: 로그인 시도');
    await page.goto('https://fanding.kr', { waitUntil: 'networkidle2' });
    await page.click('button.side-nav__login');
    await page.waitForSelector('input.fd-text-input__core[type="email"]');
    await page.type('input.fd-text-input__core[type="email"]', EMAIL);
    await page.type('input.fd-text-input__core[type="password"]', PASSWORD);
    await page.click('button[type="submit"].v-button');
    await sleep(3000);

    const stillLoggedOut = await page.$('button.side-nav__login');
    if (stillLoggedOut) {
      throw new Error('로그인 실패: 자격증명을 확인하세요.');
    }
    log('STEP 1: 로그인 성공');

    // ── STEP 2-3: 최신글 URL 결정 ────────────────────────────────────
    log('STEP 2: Privacy 시리즈 최신순 목록 조회');
    // 시리즈 페이지 렌더링·무한스크롤(~52s, Chromium 메모리 ~1.8GiB) 대신 페이지가 쓰는 목록 API를 직접 호출
    // 기본 정렬과 무관하게 항상 최신순(sOrderOption=desc) 1페이지를 요청 — 로그인 쿠키 사용을 위해 페이지 컨텍스트에서 fetch
    const posts = await page.evaluate(async () => {
      const res = await fetch('/rest/collection/post_list?iCollectionNo=1933&iLimit=20&sOrderOption=desc', { credentials: 'include' });
      if (!res.ok) throw new Error(`시리즈 목록 API 오류: HTTP ${res.status}`);
      return (await res.json()).aData?.aPostList ?? [];
    });
    log(`STEP 2: 게시글 ${posts.length}개 수집`);

    // 최신글 URL 결정 (가장 높은 post ID = 최신)
    const postNos = posts.map((p) => Number(p.iPostNo)).filter(Number.isFinite);
    const latestPostUrl = postNos.length ? `https://fanding.kr/@laofus/post/${Math.max(...postNos)}/` : null;

    if (!latestPostUrl) {
      throw new Error('라오어 Privacy 최신 게시글을 찾을 수 없습니다.');
    }
    log(`STEP 3: 최신 게시글 URL: ${latestPostUrl}`);

    // ── STEP 4: 게시글 접속 → 이미지 URL 수집 ─────────────────────
    log('STEP 4: 게시글 접속');
    // 게시글 이동 전에 등록해야 본문 이미지 응답을 놓치지 않는다
    const imageResponses = await trackImageResponses(page);
    await page.goto(latestPostUrl, { waitUntil: 'networkidle2' });
    await sleep(1000);

    // 게시글 제목 추출
    const postTitle = await page.evaluate(() => {
      const h1 = document.querySelector('h1');
      if (h1 && h1.textContent.trim()) return h1.textContent.trim();
      return document.title || '';
    });

    // 게시글 날짜 추출 — 못 찾으면 null (Java는 제목 날짜를 먼저 보고, 둘 다 없으면 실패 처리)
    // 오늘 날짜로 채우지 않는다: 지난 글이 오늘 글로 처리될 수 있고, UTC라 07:00 KST에는 전날이 된다
    const postDate = await page.evaluate(() => {
      const dateEl = document.querySelector('time, [class*="date"], [class*="Date"]');
      if (!dateEl) return null;
      const raw = dateEl.getAttribute('datetime') || dateEl.textContent.trim();
      const match = raw.match(/(\d{4})[.\-\/](\d{1,2})[.\-\/](\d{1,2})/);
      if (match) {
        return `${match[1]}-${match[2].padStart(2, '0')}-${match[3].padStart(2, '0')}`;
      }
      return null;
    });
    log(`STEP 4: 제목="${postTitle}", 날짜=${postDate}`);

    // 본문 이미지 요소 수집 — fd-editor-image 우선, 없으면 ProseMirror 컨테이너 내 img 폴백
    const findBodyImages = async () => {
      const imgs = await page.$$('img.fd-editor-image');
      if (imgs.length > 0) return imgs;
      const editor = await page.$('.tiptap.ProseMirror, .fd-editor__content');
      return editor ? editor.$$('img') : [];
    };

    const imgHandles = await findBodyImages();
    if (imgHandles.length === 0) throw new Error('게시글 본문에서 이미지를 찾을 수 없습니다.');
    log(`STEP 4: 이미지 ${imgHandles.length}개 발견`);

    // ── STEP 5: 이미지 원본 확보 ────────────────────────────────────
    // 요소 스크린샷 대신 페이지가 받은 원본 응답을 쓴다 — 고정 헤더·팝업 겹침, 레이아웃 변화와 무관 (post-images.js)
    log('STEP 5: 이미지 원본 확보 시작');
    const images = await readOriginalImages(browser, page, imgHandles, imageResponses, log);
    log(`STEP 5: 원본 ${images.length}개 완료`);

    await browser.close();
    log('완료');

    console.log(JSON.stringify({ success: true, postTitle, postDate, postUrl: latestPostUrl, images }));
  } catch (err) {
    log(`실패: ${err.message}`);
    if (browser) await browser.close();
    console.log(JSON.stringify({ success: false, error: err.message }));
    process.exit(1);
  }
})();
