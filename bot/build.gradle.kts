dependencies {
    implementation(project(":common"))
    testImplementation(testFixtures(project(":common")))
    implementation("org.telegram:telegrambots-longpolling:10.3.0")
    implementation("org.telegram:telegrambots-client:10.3.0")
    implementation("com.anthropic:anthropic-java:3.3.0")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    testImplementation("org.springframework.boot:spring-boot-starter-kafka-test")
}
