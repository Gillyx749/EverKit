pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google(); mavenCentral()
        // Tesseract4Android 4.9.0 is only on JitPack, so its library is kept here.
        maven(rootDir.resolve("forge/repo").toURI()) { content { includeGroup("cz.adaptech.tesseract4android") } }
    }
}
rootProject.name = "EverKit"
include(":core", ":app")
// The file, PDF and media engines, from the owner's FileForge app. See forge/bring-in.sh.
listOf("core", "pdf", "media", "dl", "kit", "ocr", "ui").forEach { include(":forge-$it"); project(":forge-$it").projectDir = file("forge/$it") }
// Budgeting, from the owner's BudgetHQ app. It is a copy that is changed here, not brought in again.
include(":budget-core", ":budget"); project(":budget-core").projectDir = file("budget/core"); project(":budget").projectDir = file("budget/app")
// Media, sleep, sensors, remote, private browser and AI, from the owner's GillCentre and Burner apps.
include(":gillcentre")
