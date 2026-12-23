# 기본 이미지는 digest로 고정한다 — 태그만 쓰면 같은 커밋도 빌드마다 다른 이미지가 된다. 갱신은 Dependabot PR로 한다
# ── Stage 1: Build ─────────────────────────────────────────────────────────────
FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk-alpine@sha256:22edbb1021420ae6e248519d1af07577742314d67d4c60fcbb2e285b7e47fa78 AS builder
WORKDIR /workspace

# Gradle Wrapper 및 의존성 레이어 캐싱 (소스 변경 없을 때 재사용)
COPY gradle/ gradle/
COPY gradlew settings.gradle.kts build.gradle.kts ./
RUN ./gradlew dependencies --no-daemon -q || true

# 소스 복사 및 JAR 빌드
COPY src/ src/
RUN ./gradlew bootJar --no-daemon -x test

# ── Stage 2: Runtime ────────────────────────────────────────────────────────────
FROM eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89 AS runtime
WORKDIR /app

# 보안: non-root 사용자로 실행
RUN addgroup -S appgroup && adduser -S appuser -G appgroup
USER appuser

COPY --from=builder /workspace/build/libs/app.jar app.jar

# JVM 옵션: 컨테이너 메모리 인식 + ZGC (Virtual Threads와 궁합 좋음)
# user.timezone: 컨테이너 기본 UTC면 07:00 KST 실행 시 LocalDate.now()가 전날이 되므로 KST 고정
# ExitOnOutOfMemoryError: 메모리 부족 시 반쯤 살아 있는 상태로 남지 않고 종료 → restart 정책으로 재기동
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75.0 \
               -XX:+UseZGC \
               -XX:+ExitOnOutOfMemoryError \
               -Duser.timezone=Asia/Seoul \
               -Djava.security.egd=file:/dev/./urandom"

EXPOSE 7070

# exec: 셸 구현(지금 Alpine sh는 마지막 명령을 exec한다)에 기대지 않고 java가 PID 1이 되도록 보장 — docker stop의 SIGTERM을 java가 직접 받아 server.shutdown: graceful이 동작
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
