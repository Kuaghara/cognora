plugins {
    kotlin("jvm") version "2.4.21"
    kotlin("plugin.serialization") version "2.4.21"
    application
}

group = "com.eduapp"
version = "0.1.0"

kotlin {
    jvmToolchain(21)
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("io.ktor:ktor-client-core-jvm:3.6.1")
    implementation("io.ktor:ktor-client-cio-jvm:3.6.1")
    implementation("io.ktor:ktor-client-content-negotiation-jvm:3.6.1")
    implementation("io.ktor:ktor-server-core-jvm:3.6.1")
    implementation("io.ktor:ktor-server-netty-jvm:3.6.1")
    implementation("io.ktor:ktor-server-content-negotiation-jvm:3.6.1")
    implementation("io.ktor:ktor-server-status-pages-jvm:3.6.1")
    implementation("io.ktor:ktor-server-sse-jvm:3.6.1")
    implementation("io.ktor:ktor-server-auth-jwt-jvm:3.6.1")
    implementation("io.ktor:ktor-serialization-kotlinx-json-jvm:3.6.1")
    implementation("io.insert-koin:koin-ktor:4.2.2")
    implementation("com.zaxxer:HikariCP:7.1.0")
    implementation("org.jetbrains.exposed:exposed-core:1.6.1")
    implementation("org.jetbrains.exposed:exposed-dao:1.6.1")
    implementation("org.jetbrains.exposed:exposed-jdbc:1.6.1")
    implementation("org.jetbrains.exposed:exposed-java-time:1.6.1")
    implementation("com.mysql:mysql-connector-j:26.10.0")
    implementation("org.mindrot:jbcrypt:0.4")
    implementation("org.slf4j:slf4j-simple:2.0.20")
}

dependencies {
    testImplementation(kotlin("test"))
    testImplementation("io.ktor:ktor-server-test-host-jvm:3.6.1")
    testImplementation("io.insert-koin:koin-test:4.2.2")
}

application {
    mainClass.set("com.eduapp.backen.ApplicationKt")
}
