// 라오어 Privacy 시리즈의 최신 글 주소를 찾는다

// 기본 정렬과 무관하게 항상 최신순(sOrderOption=desc) 1페이지를 요청
const POST_LIST_API = '/rest/collection/post_list?iCollectionNo=1933&iLimit=20&sOrderOption=desc';

// 가장 높은 post ID = 최신
function latestPostUrl(posts) {
  const postNos = posts.map((p) => Number(p.iPostNo)).filter(Number.isFinite);
  return postNos.length ? `https://fanding.kr/@laofus/post/${Math.max(...postNos)}/` : null;
}

async function findLatestPostUrl(page, log) {
  // 시리즈 페이지 렌더링·무한스크롤(~52s, Chromium 메모리 ~1.8GiB) 대신 페이지가 쓰는 목록 API를 직접 호출
  // 로그인 쿠키 사용을 위해 페이지 컨텍스트에서 fetch
  const posts = await page.evaluate(async (api) => {
    const res = await fetch(api, { credentials: 'include' });
    if (!res.ok) throw new Error(`시리즈 목록 API 오류: HTTP ${res.status}`);
    return (await res.json()).aData?.aPostList ?? [];
  }, POST_LIST_API);
  log(`STEP 2: 게시글 ${posts.length}개 수집`);

  const url = latestPostUrl(posts);
  if (!url) throw new Error('라오어 Privacy 최신 게시글을 찾을 수 없습니다.');
  return url;
}

module.exports = { findLatestPostUrl, latestPostUrl }; // latestPostUrl은 단위 테스트용
