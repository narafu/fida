// 게시글 본문 이미지를 원본 바이트로 확보한다 — 화면 스크린샷을 쓰지 않는다
// 요소 스크린샷은 "지금 화면에 그려진 픽셀"을 요소 좌표로 잘라낼 뿐이라, 고정 헤더(page-header, z-index 100)·
// 팝업 iframe 같은 겹침과 측정·캡처 사이의 레이아웃 변화가 그대로 결과에 섞인다(2026-08-14 미션 팝업, 2026-12-16 15:28 밀린 캡처).
// 매매표(610x802)는 뷰포트(800)보다 높아 매번 스크롤·뷰포트 밖 캡처 경로를 탔다.
// 대신 페이지가 렌더링하며 이미 받은 이미지 응답 본문을 그대로 쓴다 — CDN에 다시 요청하지 않으므로 직접 접근 차단과 무관하다

const IMAGE_LOAD_TIMEOUT_MS = 15000; // 본문 이미지 전체 로딩 대기 한도 (이미지별이 아니라 한꺼번에)

// 게시글 이동 전에 호출 — 이후 받은 이미지 응답을 요청 URL(리다이렉트 전·후 모두)로 찾을 수 있게 보관
async function trackImageResponses(page) {
  // 메모리 캐시 적중은 응답 이벤트 없이 그려진다 — 캐시를 꺼 본문 이미지가 항상 네트워크 응답으로 잡히게 한다
  await page.setCacheEnabled(false);
  const responses = new Map();
  page.on('response', (response) => {
    const request = response.request();
    if (request.resourceType() !== 'image') return;
    responses.set(withoutHash(response.url()), response);
    // 리다이렉트를 거친 경우 img.currentSrc는 최초 URL이므로 그 URL로도 찾을 수 있게 한다
    const [first] = request.redirectChain();
    if (first) responses.set(withoutHash(first.url()), response);
  });
  return responses;
}

// 본문 img 요소마다 원본 응답을 찾아 PNG(base64)로 돌려준다. 하나라도 원본을 확인하지 못하면 throw — 07:20 재시도로 넘긴다
async function readOriginalImages(browser, page, handles, responses, log = () => {}) {
  // 1) 모든 이미지 로딩을 한 번에 기다린다 — 이미지별 대기를 이어 붙이면 execFile 타임아웃(170s)을 먹는다
  const metas = await Promise.all(handles.map((handle, index) => waitForLoaded(page, handle, labelOf(index))));

  // 2) PNG 변환용 빈 페이지 — 게시글 페이지가 아닌 곳에서 디코딩해 사이트 CSP·교차 출처 캔버스 오염과 무관하게 한다
  const blank = await browser.newPage();
  try {
    const images = [];
    for (const [index, meta] of metas.entries()) {
      const label = labelOf(index);
      const response = responses.get(meta.src);
      if (!response) throw new Error(`${label} 원본 응답을 찾지 못함: ${meta.src}`);
      if (!response.ok()) throw new Error(`${label} 원본 응답 HTTP ${response.status()}: ${meta.src}`);

      // content()는 Uint8Array를 준다(puppeteer 23+) — base64 인코딩을 위해 Buffer로 감싼다
      const png = await toPng(blank, Buffer.from(await response.content()));
      verify(label, png, meta, log);
      // 크기는 Java가 이미지 수·크기·고른 순번을 로그 한 줄로 남기는 데 쓴다 — 매매표가 몇 번째인지 판단할 근거
      images.push({ base64: png.base64, mimeType: 'image/png', width: png.width, height: png.height });
    }
    return images;
  } finally {
    await blank.close();
  }
}

const labelOf = (index) => `${index + 1}번째 이미지`;

// 응답과 img를 #fragment 없는 URL로 맞춰 찾는다 — puppeteer 24부터 응답·요청 URL에 fragment가 붙어 나온다
// 응답 이벤트 리스너에서도 부르므로 던지지 않는다 — 해석 못 하는 URL은 그대로 둔다
const withoutHash = (href) => {
  if (!URL.canParse(href)) return href;
  const url = new URL(href);
  url.hash = '';
  return url.href;
};

// img 로딩이 끝날 때까지 대기 후 원본 URL·크기·화면 표시 크기를 읽는다 (data-fd-*는 Fanding이 기록한 업로드 원본 크기)
async function waitForLoaded(page, handle, label) {
  try {
    await page.waitForFunction((img) => img.complete, { timeout: IMAGE_LOAD_TIMEOUT_MS }, handle);
  } catch (e) {
    throw new Error(`${label} 로딩 미완료(${IMAGE_LOAD_TIMEOUT_MS}ms): ${e.message}`);
  }
  const meta = await handle.evaluate((img) => {
    const box = img.getBoundingClientRect();
    return {
      src: img.currentSrc || img.src,
      naturalWidth: img.naturalWidth,
      naturalHeight: img.naturalHeight,
      shownWidth: box.width,
      shownHeight: box.height,
      uploadWidth: Number(img.dataset.fdWidth) || null,
      uploadHeight: Number(img.dataset.fdHeight) || null,
    };
  });
  // complete는 로딩 실패에도 true가 된다 — 깨진 이미지는 naturalWidth가 0
  if (meta.naturalWidth === 0) throw new Error(`${label} 로딩 실패: ${meta.src}`);
  return { ...meta, src: withoutHash(meta.src) };
}

// 원본 바이트(webp 등)를 디코딩해 PNG로 다시 인코딩 — Gemini 요청이 image/png 고정이라 형식만 바꾼다
// 해상도는 원본 그대로, 색은 기본 변환(sRGB)이라 화면에 그려지던 것과 같다
async function toPng(blank, bytes) {
  return blank.evaluate(async (base64) => {
    const binary = Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));
    const bitmap = await createImageBitmap(new Blob([binary]));
    const canvas = document.createElement('canvas');
    canvas.width = bitmap.width;
    canvas.height = bitmap.height;
    const ctx = canvas.getContext('2d');
    // 투명 픽셀은 흰 배경 위에 합성 — 기존 스크린샷(흰 페이지 위 렌더링)과 같은 결과
    ctx.fillStyle = '#fff';
    ctx.fillRect(0, 0, canvas.width, canvas.height);
    ctx.drawImage(bitmap, 0, 0);
    return { base64: canvas.toDataURL('image/png').split(',')[1], width: canvas.width, height: canvas.height };
  }, bytes.toString('base64'));
}

// 방어 검사 — 받은 바이트가 화면의 그 이미지인지, 화면보다 해상도가 낮지 않은지 확인
function verify(label, png, meta, log) {
  const actual = `${png.width}x${png.height}`;
  // 같은 리소스면 디코딩 크기가 화면 img의 원본 크기와 같다 — 다르면 엉뚱한 응답을 집은 것
  if (png.width !== meta.naturalWidth || png.height !== meta.naturalHeight) {
    throw new Error(`${label} 크기 불일치: 받은 원본 ${actual}, 화면 img ${meta.naturalWidth}x${meta.naturalHeight}`);
  }
  // 화면에 그려진 것보다 작으면(썸네일 등) 기존 스크린샷보다 OCR 입력이 나빠진다
  if (png.width < Math.floor(meta.shownWidth) || png.height < Math.floor(meta.shownHeight)) {
    throw new Error(`${label} 해상도 부족: 받은 원본 ${actual}, 화면 표시 ${Math.round(meta.shownWidth)}x${Math.round(meta.shownHeight)}`);
  }
  // 업로드 원본 크기와 다르면 CDN이 변환본을 준 것 — 화면보다 낮지 않으면 OCR엔 지장 없어 경고만 남긴다
  if (meta.uploadWidth && meta.uploadHeight && (png.width !== meta.uploadWidth || png.height !== meta.uploadHeight)) {
    log(`${label} 업로드 원본(${meta.uploadWidth}x${meta.uploadHeight})과 받은 크기(${actual})가 다름`);
  }
}

module.exports = { trackImageResponses, readOriginalImages, verify, withoutHash }; // verify·withoutHash는 단위 테스트용
