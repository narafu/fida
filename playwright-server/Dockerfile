# digest 고정 — 갱신은 Dependabot PR로 한다
FROM node:26-slim@sha256:a74d637856659a6f5bb7e8e815a0c9c0be1901711ae0d0279c1e8a53e8d0c27e

# 브라우저는 puppeteer가 버전을 고정한 Chrome for Testing을 쓴다 — 이미지를 다시 빌드해도 브라우저 버전은 lock의 puppeteer 버전을 따른다
# Chrome for Testing은 153부터 linux-arm64 빌드를 낸다(@puppeteer/browsers가 153 미만만 linux64로 받음). 운영은 read_only라
# 실행 중에 받을 수 없으므로 빌드 시 /app 아래 고정 경로에 설치한다 — 런타임도 같은 경로를 읽도록 ENV로 둔다
ENV PUPPETEER_CACHE_DIR=/app/.cache/puppeteer

WORKDIR /app

COPY package*.json ./
# 1) unzip: Chrome for Testing zip 압축 해제용(slim 이미지에 없다), 설치 뒤 지운다
# 2) npm ci는 --ignore-scripts — 브라우저는 puppeteer postinstall이 아니라 다음 명령 한 곳에서만 받는다
# 3) browsers install chrome: 이 puppeteer에 고정된 chrome만 받고, --install-deps가 그 빌드에 동봉된 deb.deps로 시스템 라이브러리를 apt 설치
RUN apt-get update \
    && apt-get install -y --no-install-recommends unzip \
    && npm ci --omit=dev --ignore-scripts \
    && npx puppeteer browsers install chrome --install-deps \
    && apt-get purge -y unzip \
    && rm -rf /var/lib/apt/lists/*

COPY . .

# 브라우저를 root로 돌리지 않도록 node 이미지 기본 비특권 사용자로 실행 (/app은 root 소유 그대로 — node는 읽기·실행만 한다)
USER node

EXPOSE 3000

CMD ["node", "scrape-server.js"]
