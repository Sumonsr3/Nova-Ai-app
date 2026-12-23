pluginManagement {
    repositories {
        // এই মেশিনের local maven cache থাকলে সেটা আগে; অন্য মেশিনে সরাসরি google/mavenCentral
        if (file("/home/hatch/android-tools/local-repo").exists())
            maven { url = uri("/home/hatch/android-tools/local-repo") }
        google(); mavenCentral(); gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        if (file("/home/hatch/android-tools/local-repo").exists())
            maven { url = uri("/home/hatch/android-tools/local-repo") }
        google(); mavenCentral()
    }
}
rootProject.name = "NovaAI"
include(":app")
