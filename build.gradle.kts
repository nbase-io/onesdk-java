plugins {
    `java-library`
    `maven-publish`
}

group = "im.onecloud"
version = "1.0.0"
description = "OneSDK for Java — OneMessage 서버 API 클라이언트(발송 · 이벤트 · 사용자 · 웹훅 검증)"

repositories {
    mavenCentral()
}

java {
    // JDK 17 로 빌드해도 Java 11 바이트코드 · API 로 만든다(아래 options.release)
    withSourcesJar()
    withJavadocJar()
}

dependencies {
    // 런타임 의존성 없음(java.net.http + 내장 JSON). 메시지 큐를 쓰는 앱만 AMQP 드라이버를 직접 추가한다
    compileOnly("com.rabbitmq:amqp-client:5.39.0")
    testImplementation("com.rabbitmq:amqp-client:5.39.0")
    testImplementation(platform("org.junit:junit-bom:5.13.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(11)
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:unchecked", "-Xlint:deprecation"))
}

tasks.withType<Javadoc>().configureEach {
    (options as StandardJavadocDocletOptions).apply {
        encoding = "UTF-8"
        charSet = "UTF-8"
        docEncoding = "UTF-8"
        addStringOption("Xdoclint:none", "-quiet")
    }
}

tasks.jar {
    manifest {
        attributes(
            "Automatic-Module-Name" to "im.onecloud.onesdk",
            "Implementation-Title" to "onesdk-java",
            "Implementation-Version" to project.version,
            "Implementation-Vendor" to "OneCloud",
        )
    }
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            artifactId = "onesdk-java"
            from(components["java"])
            pom {
                name.set("OneSDK for Java")
                description.set(project.description)
                url.set("https://www.onecloud.im")
                licenses {
                    license {
                        name.set("MIT License")
                        url.set("https://opensource.org/licenses/MIT")
                    }
                }
                scm {
                    url.set("https://github.com/nbase-io/onesdk-java")
                    connection.set("scm:git:https://github.com/nbase-io/onesdk-java.git")
                }
                developers {
                    developer {
                        id.set("onecloud")
                        name.set("OneCloud")
                    }
                }
            }
        }
    }
    repositories {
        // 배포 전 확인용: ./gradlew publishAllPublicationsToLocalRepository → build/repo
        maven {
            name = "local"
            url = uri(layout.buildDirectory.dir("repo"))
        }
    }
}
