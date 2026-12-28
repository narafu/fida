plugins {
    java
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.spring.dependency.mgmt)
    alias(libs.plugins.spotless)
}

group = "com.fida"
version = "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

configurations {
    compileOnly {
        extendsFrom(configurations.annotationProcessor.get())
    }
}

// OCR 재생 비교 도구(OcrReplayRunner) 전용 소스셋 — 운영 코드와 같은 패키지에서 package-private 클래스를 쓰되 일반 테스트에서는 빠진다
val replay: SourceSet by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output + sourceSets.test.get().output
    runtimeClasspath += sourceSets.main.get().output + sourceSets.test.get().output
}
configurations[replay.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[replay.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())

repositories {
    mavenCentral()
}

dependencies {
    // Spring Boot Core
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.restclient)
    implementation(libs.spring.boot.starter.actuator)
    implementation(libs.spring.boot.starter.validation)

    // API Documentation
    implementation(libs.springdoc.openapi.webmvc.ui)

    // Lombok
    annotationProcessor(libs.lombok)
    testAnnotationProcessor(libs.lombok)

    // Testing
    testImplementation(libs.spring.boot.starter.webmvc.test)
    testImplementation(libs.archunit.junit5)
}

tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    archiveFileName.set("app.jar")
}

// 로컬 실행: local 프로필과 .env를 기본으로 쓴다 — 다른 프로필은 --args='--spring.profiles.active=...'
tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    systemProperty("spring.profiles.active", "local")
    // 셸에 export된 FIDA_SCHEDULER_ENABLED가 yml보다 우선하므로 여기서도 끈다
    systemProperty("fida.scheduler.enabled", "false")
    systemProperty("spring.config.import", "optional:file:.env[.properties]")
}

tasks.named<Test>("test") {
    useJUnitPlatform()
    jvmArgs("-XX:+EnableDynamicAgentLoading")
    systemProperty("junit.jupiter.execution.parallel.enabled", "true")
    systemProperty("junit.jupiter.execution.parallel.mode.default", "concurrent")
    systemProperty("junit.jupiter.execution.parallel.config.strategy", "dynamic")
}

// 수동 실행: OCR_REPLAY_DIR=... GEMINI_API_KEY=... bash gradlew ocrReplay -i
tasks.register<Test>("ocrReplay") {
    description = "보관 이미지로 Gemini 프롬프트·모델 조합을 다시 돌려 비교한다 (수동 실행)"
    group = "verification"
    testClassesDirs = replay.output.classesDirs
    classpath = replay.runtimeClasspath
    useJUnitPlatform()
    jvmArgs("-XX:+EnableDynamicAgentLoading")
}

// 재생 도구가 운영 코드 변경으로 깨지지 않았는지는 check가 컴파일로 확인한다
tasks.named("check") {
    dependsOn(tasks.named(replay.classesTaskName))
}

// import 순서·공백만 맞춘다 — 전체 재포맷은 하지 않는다
spotless {
    java {
        importOrder("", "javax|java", "\\#")
        removeUnusedImports()
        trimTrailingWhitespace()
        endWithNewline()
    }
}
