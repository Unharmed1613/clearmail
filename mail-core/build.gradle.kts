// Mail protocols and MIME, copied from Thunderbird for Android. See UPSTREAM.md. Apache License 2.0.
plugins {
    `java-library`
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<Test> {
    // For the mocks in the copied tests.
    jvmArgs("-XX:+EnableDynamicAgentLoading", "-Djdk.attach.allowAttachSelf=true")
    maxParallelForks = 2
}

dependencies {
    api(libs.jetbrains.annotations)
    implementation(libs.androidx.annotation)
    implementation(libs.mime4j.core)
    implementation(libs.mime4j.dom)
    api(libs.okio)
    implementation(libs.okhttp)
    implementation(libs.commons.io)
    implementation(libs.jzlib)
    implementation(libs.jutf7)
    implementation(libs.httpclient5)
    implementation(libs.moshi)
    implementation(libs.jsoup)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.assertk)
    testImplementation(libs.mockito.kotlin)
    testImplementation(libs.icu4j.charset)
}
