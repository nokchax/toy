import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    kotlin("plugin.jpa")
}

dependencies {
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
