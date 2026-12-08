import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    kotlin("plugin.jpa")
    `java-test-fixtures`
}

dependencies {
    // api 는 루트의 implementation BOM 을 받지 않는 testFixtures 컴파일에도 버전이 필요하다
    testFixturesImplementation(platform(SpringBootPlugin.BOM_COORDINATES))
    api("org.springframework.boot:spring-boot-starter-data-jpa")
    api("org.springframework.boot:spring-boot-starter-flyway")

    runtimeOnly("org.flywaydb:flyway-mysql")
    runtimeOnly("com.mysql:mysql-connector-j")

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
