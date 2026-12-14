plugins {
    java
    id("org.jetbrains.intellij.platform") version "2.19.0"
}

group = "org.agty"
version = "0.17.7"

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

dependencies {
    intellijPlatform {
        val localIde = providers.gradleProperty("localIdePath")
        val androidStudioVersion = providers.gradleProperty("androidStudioVersion")
        when {
            localIde.isPresent -> local(localIde.get())
            androidStudioVersion.isPresent -> androidStudio(androidStudioVersion.get())
            else -> intellijIdea("2025.3")
        }
        javaCompiler()
        // GoLand/PyCharm installations may omit the bundled testFramework.jar.
        testFramework(org.jetbrains.intellij.platform.gradle.TestFrameworkType.Platform)
    }
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("org.commonmark:commonmark:0.24.0")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.24.0")
    implementation("org.commonmark:commonmark-ext-gfm-strikethrough:0.24.0")
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    // IntelliJ's test bootstrap also loads JUnit 4 interfaces.
    testImplementation("junit:junit:4.13.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java { toolchain { languageVersion = JavaLanguageVersion.of(21) } }
tasks.withType<JavaCompile>().configureEach { options.encoding = "UTF-8" }
tasks.named<org.jetbrains.intellij.platform.gradle.tasks.BuildSearchableOptionsTask>("buildSearchableOptions") {
    // Index our settings without starting unrelated bundled cloud services (e.g. Grazie).
    // IDEA also loads the core and required plugin dependencies automatically.
    systemProperty("idea.load.plugins.id", "org.agty.aiassistant")
}
tasks.test {
    useJUnitPlatform()
    systemProperty("fixture.classes", sourceSets["test"].output.classesDirs.asPath)
    systemProperty("jcef.smoke", providers.gradleProperty("jcefSmoke").getOrElse("false"))
    systemProperty("real.codex.smoke", providers.gradleProperty("realCodexSmoke").getOrElse("false"))
    systemProperty("real.whisper.python", providers.gradleProperty("whisperPython").getOrElse(""))
    systemProperty("real.whisper.model", providers.gradleProperty("whisperModel").getOrElse("small"))
    if (providers.gradleProperty("jcefSmoke").getOrElse("false").toBoolean()) {
        // Chromium's external extension provider otherwise creates jbr/lib/extensions in the
        // immutable Gradle SDK transform, breaking the next fresh daemon / IDE project import.
        systemProperty("ide.browser.jcef.extra.args", "--disable-extensions,--disable-default-apps")
    }
}

intellijPlatform {
    pluginVerification {
        ides {
            current()
            providers.gradleProperty("verifyIdePath").orNull?.let { local(file(it)) }
            providers.gradleProperty("verifyIdePaths").orNull?.split(';')
                ?.map(String::trim)?.filter(String::isNotEmpty)?.distinct()?.forEach { local(file(it)) }
        }
    }
    pluginConfiguration {
        ideaVersion { sinceBuild = "242"; untilBuild = "253.*" }
    }
}
