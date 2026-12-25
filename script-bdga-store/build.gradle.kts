plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    compileOnly(libs.cereal.sdk)
    implementation(libs.bundles.cereal.base)
    implementation(libs.bundles.kotlin.coroutines)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.bundles.ktor.client)

    implementation(project(":script-common"))
    implementation(project(":command"))
    implementation(project(":command-monitoring"))
    implementation(project(":scraping-common"))

    testImplementation(libs.cereal.sdk)
    testImplementation(libs.bundles.testing)
    testImplementation(libs.cereal.test.utils)
    testImplementation(testFixtures(project(":script-common")))
}

tasks.test {
    useJUnitPlatform {
        excludeTags("integration")
    }
}

tasks.register<Test>("integrationTest") {
    // Gradle 9 no longer points extra Test tasks at the test source set, so without this no tests run.
    testClassesDirs =
        sourceSets.test
            .get()
            .output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform {
        includeTags("integration")
    }
    description = "Runs only the integrations tests."
    group = "verification"
}

kotlin {
    jvmToolchain(21)
}
