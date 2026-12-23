import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    kotlin("plugin.jpa")
    `java-test-fixtures`
}

dependencies {
    // api 는 루트의 implementation BOM 을 받지 않는 testFixtures 컴파일에도 버전이 필요하다
    testFixturesImplementation(platform(SpringBootPlugin.BOM_COORDINATES))
    testFixturesImplementation("org.springframework:spring-web")
    api("org.springframework.boot:spring-boot-starter-data-jpa")
    api("org.springframework.boot:spring-boot-starter-flyway")
    api("org.springframework.boot:spring-boot-starter-kafka")
    testImplementation("org.springframework.boot:spring-boot-starter-kafka-test")

    runtimeOnly("org.flywaydb:flyway-mysql")
    runtimeOnly("com.mysql:mysql-connector-j")

    implementation("org.jsoup:jsoup:1.24.1")
    // 원격 브라우저(compose 의 browser 서비스, selenium/standalone-chromium 와 같은 버전)에 붙는다
    implementation("org.seleniumhq.selenium:selenium-remote-driver:4.52.0")
    implementation("org.seleniumhq.selenium:selenium-chrome-driver:4.52.0")
    implementation("org.seleniumhq.selenium:selenium-support:4.52.0")
    testRuntimeOnly("com.h2database:h2")

    compileOnly(platform(SpringBootPlugin.BOM_COORDINATES))
    compileOnly("org.springframework:spring-web")
    compileOnly("jakarta.servlet:jakarta.servlet-api")
    testImplementation("org.springframework:spring-web")
    testImplementation("jakarta.servlet:jakarta.servlet-api")

    compileOnly("tools.jackson.core:jackson-databind")
    testImplementation("tools.jackson.core:jackson-databind")
    testImplementation("tools.jackson.module:jackson-module-kotlin")
}

allOpen {
    annotation("jakarta.persistence.Entity")
    annotation("jakarta.persistence.MappedSuperclass")
    annotation("jakarta.persistence.Embeddable")
}
