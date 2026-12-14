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
    versionCatalogs {
        create("libs") {
            from(files("third_party/llama.cpp/examples/llama.android/gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "Qwen4Phone"
include(":app")
include(":llamaNative")
project(":llamaNative").projectDir = file("third_party/llama.cpp/examples/llama.android/lib")
