#!/usr/bin/env node
// scrape-server.js
// scrape-fanding.js를 HTTP 서버로 감싸서 FIDA(Java)에서 호출할 수 있게 함.
//
// 실행: FANDING_EMAIL=... FANDING_PASSWORD=... node scrape-server.js
// 포트: 3000
// 엔드포인트: GET /scrape, GET /health

const http = require('http');
const { execFile } = require('child_process');
const path = require('path');
const { launchBrowser } = require('./browser');
const { failureCode } = require('./scrape-error');

const PORT = process.env.PORT || 3000;
const SCRIPT = path.join(__dirname, 'scrape-fanding.js');

// 스크래핑 동시 실행 방지 플래그 — 브라우저 2개 동시 기동 시 free tier 메모리 초과 위험
let scraping = false;
// 브라우저 기동 셀프테스트 결과 — null(진행 중)·true(성공)·false(실패). 성공 전에는 /health가 503이라 배포 게이트가 기동 불가를 잡는다
let browserReady = null;

const server = http.createServer((req, res) => {
  if (req.method === 'GET' && req.url === '/health') {
    if (browserReady) respondJson(res, 200, { status: 'ok' });
    else respondJson(res, 503, { status: browserReady === null ? 'starting' : 'browser launch failed' });
    return;
  }

  if (req.method === 'GET' && req.url === '/scrape') {
    runScraper(res, '/scrape');
    return;
  }

  res.writeHead(404);
  res.end();
});

// 자식 프로세스를 비동기로 실행 — 이벤트 루프를 막지 않아 스크래핑 중에도 /health 응답 가능
function runScraper(res, label) {
  if (scraping) {
    console.warn(`[${new Date().toISOString()}] ${label} 거부 — 스크래핑 이미 진행 중`);
    respondJson(res, 503, { success: false, error: 'scrape already in progress' });
    return;
  }
  scraping = true;
  const start = Date.now();
  console.log(`[${new Date().toISOString()}] ${label} 요청 수신`);

  execFile('node', [SCRIPT], {
    env: process.env,
    maxBuffer: 100 * 1024 * 1024,
    timeout: 170000, // 정상 ~91s(1 vCPU 기준) 대비 여유. Java RestClient(`scraperRestClient`) read 180s보다 짧게 — 타임아웃 시 Java가 상세 오류 바디를 받도록
  }, (error, stdout, stderr) => {
    scraping = false;
    const elapsed = ((Date.now() - start) / 1000).toFixed(1);
    if (error) {
      const details = {
        code: failureCode(stdout), // 실패 원인 코드 — Java가 알림 요약을 고른다
        error: error.message,
        status: error.code ?? null,
        signal: error.signal ?? null,
        stdout: tail(stdout),
        stderr: tail(stderr),
      };
      console.error(`[${new Date().toISOString()}] ${label} 실패 (${elapsed}s):`, JSON.stringify(details));
      respondJson(res, 500, { success: false, ...details });
      return;
    }
    console.log(`[${new Date().toISOString()}] ${label} 완료 (${elapsed}s)`);
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(stdout.toString());
  });
}

function respondJson(res, status, body) {
  res.writeHead(status, { 'Content-Type': 'application/json' });
  res.end(JSON.stringify(body));
}

function tail(value) {
  if (!value) return '';
  const text = Buffer.isBuffer(value) ? value.toString('utf8') : String(value);
  return text.slice(-4000);
}

// 시작 시 한 번만 브라우저 기동을 확인한다 — 매 헬스체크마다 띄우면 메모리 한도(2048m)에서 스크래핑과 겹친다
async function selfTestBrowser() {
  // 셀프테스트 중 /scrape가 브라우저를 하나 더 띄우지 않도록 같은 플래그로 막는다
  scraping = true;
  let browser;
  try {
    browser = await launchBrowser();
    const page = await browser.newPage();
    await page.setContent('<p>ok</p>');
    const version = await browser.version();
    browserReady = true;
    console.log(`[${new Date().toISOString()}] 브라우저 기동 셀프테스트 성공 (${version})`);
  } catch (e) {
    browserReady = false;
    console.error(`[${new Date().toISOString()}] 브라우저 기동 셀프테스트 실패:`, e.message);
  } finally {
    if (browser) await browser.close().catch(() => {});
    scraping = false;
  }
}

server.listen(PORT, () => {
  console.log(`Scrape server 시작: http://localhost:${PORT}`);
  selfTestBrowser();
});
