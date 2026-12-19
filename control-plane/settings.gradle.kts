rootProject.name = "control-plane"

include(
    "services:control-plane-api",
    "libs:tenant-directory-client",
    "libs:tenant-schema",
)

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
    }
}
