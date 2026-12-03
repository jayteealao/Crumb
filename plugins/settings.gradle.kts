dependencyResolutionManagement {
    repositories {
        google()
        // Google's mirror of Maven Central, tried first (see settings.gradle).
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}
