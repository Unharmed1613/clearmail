package eu.clearmail.app.info

import eu.clearmail.app.R

/** What the shared info page (InfoScreen.kt) shows about this app. */
val ThisApp = InfoApp(
    name = "clearmail",
    icon = R.drawable.ic_launcher_foreground,
    websiteLanguages = setOf(
        "en", "ar", "de", "es", "fr", "hi", "id", "it", "nl", "pl", "pt-br", "ru", "sl", "tr", "uk", "zh-hans", "zh-hant",
    ),
    // From `gradlew :app:dependencies --configuration releaseRuntimeClasspath`.
    libraries = listOf(
        InfoLibrary("Mail core from Thunderbird for Android (K-9 Mail), changed", Apache2),
        InfoLibrary("Jetpack Compose, Material 3", Apache2),
        InfoLibrary("AndroidX (Activity, Core, DataStore, Lifecycle, Navigation, Room, WebKit, WorkManager)", Apache2),
        InfoLibrary("Kotlin, kotlinx.coroutines, kotlinx.serialization", Apache2),
        InfoLibrary("Moshi, OkHttp, Okio", Apache2),
        InfoLibrary("Apache Commons IO, HttpClient, HttpCore, James Mime4j", Apache2),
        InfoLibrary("Guava ListenableFuture, JSpecify", Apache2),
        InfoLibrary("Protocol Buffers (AndroidX DataStore)", Protobuf),
        // The file holds the copyright lines and the licenses of jsoup, JZlib and the others.
        InfoLibrary("jsoup, JZlib and all copyright notices", InfoLicense("Copyright notices", R.raw.licenses)),
    ),
)
