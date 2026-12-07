dependencies {
    implementation(project(":crawl-core"))
    testImplementation(testFixtures(project(":common")))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-thymeleaf")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-client")
    // 구글 캘린더 응답(Kotlin data class)을 읽는다. 없으면 기본값(빈 목록)으로 읽혀 일정이 안 보인다
    implementation("tools.jackson.module:jackson-module-kotlin")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.security:spring-security-test")
}
