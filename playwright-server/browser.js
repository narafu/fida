// 운영 Chromium 기동 인자 — 스크래퍼와 기동 셀프테스트가 같은 설정을 쓰도록 한곳에 둔다
const puppeteer = require('puppeteer');

const LAUNCH_ARGS = [
  '--no-sandbox',
  '--disable-setuid-sandbox',
  '--disable-dev-shm-usage',
  '--disable-gpu',
  '--disable-software-rasterizer',
  '--disable-background-networking',
  '--disable-breakpad',
  '--disable-crashpad',
  '--disable-crash-reporter',
];

const launchBrowser = () => puppeteer.launch({ headless: 'new', args: LAUNCH_ARGS });

module.exports = { launchBrowser };
