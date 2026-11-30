import org.gradle.api.initialization.resolve.RepositoriesMode

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "RelayTrax"
include(":app")
include(":core:domain")
include(":core:platform")
include(":core:data")
include(":core:security")
include(":core:delivery")
include(":core:telegram")
include(":core:update")
include(":core:ui")
