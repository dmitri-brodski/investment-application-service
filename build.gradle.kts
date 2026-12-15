plugins {
    java
    id("org.springframework.boot") version "4.2.0"
}

repositories {
    mavenCentral()
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

dependencies {
    val springBootBom = org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES
    implementation(platform(springBootBom))
    annotationProcessor(platform(springBootBom))

    compileOnly("org.projectlombok:lombok")
    annotationProcessor("org.projectlombok:lombok")

    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-liquibase")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.3.0")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.wrapper {
    gradleVersion = "9.9.4"
    distributionSha256Sum = "b2e9488498a2495d12f499d55c9a16fc48b1961ef051d384e13276e333de9f9b"
}

tasks.test {
    useJUnitPlatform {
        excludeTags("postgres")
    }
}

val integrationTest = tasks.register<Test>("integrationTest") {
    description = "Runs integration tests against the configured PostgreSQL database."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform {
        includeTags("postgres")
    }
    shouldRunAfter(tasks.test)
    // The test database is external to Gradle's input snapshot.
    outputs.upToDateWhen { false }
    outputs.cacheIf { false }
}

tasks.check {
    dependsOn(integrationTest)
}
