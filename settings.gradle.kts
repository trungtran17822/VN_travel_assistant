pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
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

rootProject.name = "SmartHeritageKit"

include(":app")
include(":core:thermal")
include(":core:orchestrator")
include(":core:citypack")
include(":core:input_source")
include(":core:ai_runtime")
include(":feature:georag")
include(":feature:timelens_ar")
include(":feature:voice_guide")
include(":feature:camera_ar")
