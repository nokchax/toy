import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    kotlin("plugin.jpa")
    // 테스트에서 함께 쓰는 준비물 (분류 목록 채우기 등). bot · internal · external 테스트가 testFixtures(project(":common")) 로 쓴다
    `java-test-fixtures`
}

dependencies {
    // api 는 루트의 implementation BOM 을 받지 않는 testFixtures 컴파일에도 버전이 필요하다
    testFixturesImplementation(platform(SpringBootPlugin.BOM_COORDINATES))
    api("org.springframework.boot:spring-boot-starter-data-jpa")
    api("org.springframework.boot:spring-boot-starter-flyway")

    runtimeOnly("org.flywaydb:flyway-mysql")
    runtimeOnly("com.mysql:mysql-connector-j")

    // 웹 앱(internal · external)만 쓰는 RequestLogFilter 용. bot · crawler 에는 들어가지 않는다
    compileOnly(platform(SpringBootPlugin.BOM_COORDINATES))
    compileOnly("org.springframework:spring-web")
    compileOnly("jakarta.servlet:jakarta.servlet-api")
    testImplementation("org.springframework:spring-web")
    testImplementation("jakarta.servlet:jakarta.servlet-api")

    // 구글 캘린더 (common/calendar): RestClient 가 있는 앱(bot · internal · external)에서만 뜬다 (CalendarConfig 의 @ConditionalOnClass)
    compileOnly("tools.jackson.core:jackson-databind")
    testImplementation("tools.jackson.core:jackson-databind")
    testImplementation("tools.jackson.module:jackson-module-kotlin")
}

allOpen {
    annotation("jakarta.persistence.Entity")
    annotation("jakarta.persistence.MappedSuperclass")
    annotation("jakarta.persistence.Embeddable")
}
