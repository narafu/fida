// 브라우저에 넘길 환경변수 — puppeteer는 기본으로 부모 환경을 모두 물려주므로 외부 페이지를 여는 Chrome에서 Fanding 계정을 뺀다
const browserEnv = (env) => Object.fromEntries(Object.entries(env).filter(([name]) => !name.startsWith('FANDING_')));

module.exports = { browserEnv };
