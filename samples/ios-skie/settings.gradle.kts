pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

rootProject.name = "kmatch-skie-sample"

// KMATCH_LOCAL=1 builds the framework from this repository's sources instead
// of the artifact on Maven Central: the way to check, before a release, that
// the next version is still consumable from Swift (verify.sh does both).
if (System.getenv("KMATCH_LOCAL") == "1") {
    includeBuild("../..") {
        dependencySubstitution {
            substitute(module("io.github.likhithsj:kmatch")).using(project(":"))
        }
    }
}
