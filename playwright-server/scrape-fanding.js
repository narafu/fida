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
//   { success: true, postTitle, postDate: "YYYY-MM-DD" 또는 null(페이지에서 못 찾음), postUrl, images: [{ base64, mimeType, width, height }] }
//   { success: false, code: 원인 코드(scrape-error.js) 또는 null, error }

const { launchBrowser } = require('./browser');
const { login } = require('./fanding-login');
const { findLatestPostUrl } = require('./latest-post');
const { readPost } = require('./post-page');
const { CODES, ScrapeError, toFailure } = require('./scrape-error');

const credentials = { email: process.env.FANDING_EMAIL, password: process.env.FANDING_PASSWORD };
const log = (msg) => console.error(`[scraper ${new Date().toISOString()}] ${msg}`);

async function scrape(browser) {
  const page = await browser.newPage();
  await page.setViewport({ width: 1280, height: 800 });

  log('STEP 1: 로그인 시도');
  await login(page, credentials);
  log('STEP 1: 로그인 성공');

  log('STEP 2: Privacy 시리즈 최신순 목록 조회');
  const postUrl = await findLatestPostUrl(page, log);
  log(`STEP 3: 최신 게시글 URL: ${postUrl}`);

  return readPost(browser, page, postUrl, log);
}

async function startBrowser() {
  log('브라우저 시작');
  try {
    return await launchBrowser();
  } catch (err) {
    throw new ScrapeError(CODES.BROWSER_LAUNCH_FAILED, err.message);
  }
}

async function main() {
  let browser;
  try {
    if (!credentials.email || !credentials.password) {
      throw new Error('FANDING_EMAIL or FANDING_PASSWORD not set');
    }
    browser = await startBrowser();
    log('브라우저 시작 완료');
    const post = await scrape(browser);
    await browser.close();
    log('완료');
    console.log(JSON.stringify({ success: true, ...post }));
  } catch (err) {
    log(`실패: ${err.message}`);
    // 정리 실패가 원래 원인을 가리지 않게 한다
    await browser?.close().catch((e) => log(`브라우저 종료 실패: ${e.message}`));
    console.log(JSON.stringify(toFailure(err)));
    process.exit(1);
  }
}

main();
