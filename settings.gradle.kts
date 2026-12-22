pluginManagement {
    repositories {
        google { content { includeGroupByRegex("com\\.android.*"); includeGroupByRegex("androidx\\..*"); includeGroup("com.google.testing.platform") } }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google { content { includeGroupByRegex("com\\.android.*"); includeGroupByRegex("androidx\\..*"); includeGroup("com.google.testing.platform"); includeGroup("com.google.android.material"); includeGroup("com.google.android.gms"); includeGroup("com.google.firebase") } }
        mavenCentral()
    }
}
rootProject.name = "FinScope"
include(":core", ":labkit", ":app")
