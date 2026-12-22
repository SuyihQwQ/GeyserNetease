plugins {
    id("java")
    id("com.gradleup.shadow") version "9.4.1"
}

group = "nc.geyserext"
version = "1.13.5"

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

repositories {
    // 国内镜像优先（Maven Central / Gradle 插件依赖），官方仓库兜底
    maven("https://mirrors.cloud.tencent.com/nexus/repository/maven-public/")
    maven("https://maven.aliyun.com/repository/public")
    maven("https://maven.aliyun.com/repository/google")
    mavenCentral()
    // Geyser / Cloudburst 快照仓库（国内无同步镜像，需直连）
    maven("https://repo.opencollab.dev/main/")
    maven("https://repo.opencollab.dev/maven-snapshots/")
}

dependencies {
    // Geyser core — provided by the Geyser platform at runtime (Geyser 2.12.2)
    compileOnly("org.geysermc.geyser:core:2.12.2-SNAPSHOT") {
        exclude(group = "com.google.code.gson", module = "gson")
        exclude(group = "org.cloudburstmc.netty", module = "netty-transport-raknet")
    }

    // Protocol library — provided by Geyser at runtime
    compileOnly("org.cloudburstmc.protocol:common:3.0.0.Beta15-20261129.211426-8")
    compileOnly("org.cloudburstmc.protocol:bedrock-codec:3.0.0.Beta15-20261129.211426-8")
    compileOnly("org.cloudburstmc.protocol:bedrock-connection:3.0.0.Beta15-20261129.211426-8")

    // RakNet / Netty — provided by Geyser at runtime
    compileOnly("org.cloudburstmc.netty:netty-transport-raknet:2.0.0.CR6-20261211.185005-30")
    compileOnly("org.cloudburstmc.netty:netty-transport-nethernet:2.0.0.CR6-20261211.185005-30")
    compileOnly("io.netty:netty-transport:4.2.20.Final")
    compileOnly("io.netty:netty-buffer:4.2.20.Final")
    compileOnly("io.netty:netty-codec:4.2.20.Final")
    compileOnly("io.netty:netty-common:4.2.20.Final")
    compileOnly("io.netty:netty-handler:4.2.20.Final")
    compileOnly("com.google.code.gson:gson:2.10.1")
    compileOnly("it.unimi.dsi:fastutil:8.5.15")
    compileOnly("org.cloudburstmc.math:immutable:2.0")

    // Bundled into shadowJar (implementation)
    implementation("org.yaml:snakeyaml:2.2")
    implementation("com.fasterxml.jackson.core:jackson-annotations:2.17.0")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.17.0")
    implementation("com.fasterxml.jackson.dataformat:jackson-dataformat-yaml:2.17.0")
    implementation("org.bitbucket.b_c:jose4j:0.9.4")

    // 协议编解码自检需要 protocol 库与 netty/math/fastutil
    testImplementation("org.cloudburstmc.protocol:common:3.0.0.Beta15-20261129.211426-8")
    testImplementation("org.cloudburstmc.protocol:bedrock-codec:3.0.0.Beta15-20261129.211426-8")
    testImplementation("io.netty:netty-buffer:4.2.20.Final")
    testImplementation("io.netty:netty-transport:4.2.20.Final")
    testImplementation("io.netty:netty-codec:4.2.20.Final")
    testImplementation("io.netty:netty-handler:4.2.20.Final")
    testImplementation("io.netty:netty-resolver:4.2.20.Final")
    testImplementation("org.cloudburstmc.netty:netty-transport-raknet:2.0.0.CR6-20261211.185005-30")
    testImplementation("org.cloudburstmc.math:immutable:2.0")
    testImplementation("it.unimi.dsi:fastutil:8.5.15")
}

tasks.shadowJar {
    archiveFileName = "GeyserNeteaseExtension.jar"
    dependencies {
        include(dependency("org.yaml:snakeyaml:2.2"))
        include(dependency("com.fasterxml.jackson.core:jackson-databind:2.17.0"))
        include(dependency("com.fasterxml.jackson.core:jackson-annotations:2.17.0"))
        include(dependency("com.fasterxml.jackson.core:jackson-core:2.17.0"))
        include(dependency("com.fasterxml.jackson.dataformat:jackson-dataformat-yaml:2.17.0"))
        include(dependency("org.bitbucket.b_c:jose4j:0.9.4"))
    }
    // Strip dependency license files and service descriptors (not needed at runtime)
    exclude("META-INF/LICENSE", "META-INF/NOTICE", "META-INF/*LICENSE*", "META-INF/*NOTICE*",
        "META-INF/thirdparty-LICENSE", "META-INF/maven/**", "META-INF/services/**",
        "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA",
        "META-INF/versions/**/module-info.class")
    relocate("com.fasterxml.jackson", "nc.geyserext.shaded.jackson")
    relocate("org.yaml.snakeyaml", "nc.geyserext.shaded.yaml")
    relocate("org.jose4j", "nc.geyserext.shaded.jose4j")
}
