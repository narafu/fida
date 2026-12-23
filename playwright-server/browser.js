// 운영 브라우저(Chrome for Testing) 기동 인자 — 스크래퍼와 기동 셀프테스트가 같은 설정을 쓰도록 한곳에 둔다
const puppeteer = require('puppeteer');
const { browserEnv } = require('./browser-env');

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

// headless: true가 현재 헤드리스 모드다('new'는 puppeteer 22 시절 값, 24부터 옵션 타입에 없음)
const launchBrowser = () => puppeteer.launch({ headless: true, args: LAUNCH_ARGS, env: browserEnv(process.env) });

module.exports = { launchBrowser };
