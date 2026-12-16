plugins {
    // AGP stays on 8.7.x: 8.5.x is rejected by the Compose 1.9 / lifecycle 2.9 AAR metadata, and 8.6.x brings nothing but a
    // lintVital failure on the bundled org.json.
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.1.0" apply false
    id("org.jetbrains.kotlin.jvm") version "2.1.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.0" apply false
}
