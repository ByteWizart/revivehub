pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Só para a biblioteca de rede do servidor Bedrock (mesmo repositório que o servidor usa).
        maven {
            url = uri("https://repo.opencollab.dev/maven-snapshots/")
            mavenContent { snapshotsOnly() }
            content { includeGroup("dev.opencollab") }
        }
    }
}
rootProject.name = "CellHost"
include(":app")
