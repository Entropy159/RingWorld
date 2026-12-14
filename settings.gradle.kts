pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        maven("https://maven.fabricmc.net/") { name = "FabricMC" }
        maven("https://maven.kikugie.dev/releases/") { name = "KikuGie Releases" }
        maven("https://maven.kikugie.dev/snapshots/") { name = "KikuGie Snapshots" }
    }
}

plugins {
    // Check the latest version on https://stonecutter.kikugie.dev/blog/changes/0.10
    id("dev.kikugie.stonecutter") version "0.10.1"

    // Used for cross-compat for 26.1+ and older versions (https://codeberg.org/KikuGie/loom-back-compat)
    id("dev.kikugie.loom-back-compat") version "0.4.3"

    // Sometimes it is needed to make Gradle run at all, so it doesn't hurt to have
    // (https://github.com/gradle/foojay-toolchains)
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

// See https://stonecutter.kikugie.dev/wiki/v2/reference/fletching-table/
dependencyResolutionManagement {
    repositories {
        maven("https://maven.kikugie.dev/snapshots/") { name = "KikuGie Snapshots" }
    }

    versionCatalogs {
        create("ft") { from("dev.kikugie.fletching-table:fletching-table.catalog:0.2.0-beta.3") }
    }
}

stonecutter {
    create(rootProject) {
        // See https://stonecutter.kikugie.dev/wiki/v2/guides/tools/minecraft-changes
        versions("26.3")
    }
}

gradle.lifecycle.beforeProject {
    repositories {
        /**
         * Restricts dependency search of the given [groups] to the [maven URL][url],
         * improving the setup speed.
         */
        fun strictMaven(url: String, alias: String, vararg groups: String) = exclusiveContent {
            forRepository { maven(url) { name = alias } }
            filter { groups.forEach(::includeGroup) }
        }
        strictMaven("https://www.cursemaven.com", "CurseForge", "curse.maven")
        strictMaven("https://api.modrinth.com/maven", "Modrinth", "maven.modrinth")
        strictMaven("https://maven.kikugie.dev/snapshots", "KikuGie Snapshots", "dev.kikugie.fletching-table")
        strictMaven("https://maven.entropy159.dev/releases", "Entropy159", "dev.entropy159")
    }
}

rootProject.name = "RingWorld"
