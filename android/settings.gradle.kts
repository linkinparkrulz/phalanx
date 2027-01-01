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
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "phalanx"
include(":app", ":demo", ":core:collaboration", ":core:designsystem", ":core:dojo", ":core:model", ":core:signer", ":dojotest", ":messagingtest", ":signingtest")
include(":infrastructure:ashigaru-client", ":infrastructure:soroban")
include(":features:backup", ":features:phone", ":features:proposals", ":features:walletcreation")
