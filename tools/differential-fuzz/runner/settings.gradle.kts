// Runs generated cases through kmatch. By default it tests THIS working tree
// (a composite build of the repository root); set KMATCH_VERSION=1.1.0 (or
// later) to test a published artifact from Maven Central instead. Versions
// before 1.1.0 lack API the runner exercises; fuzz those from the v1.0.1 tag.
pluginManagement { repositories { mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { mavenCentral() } }
rootProject.name = "kmatch-differential-fuzz"

if (System.getenv("KMATCH_VERSION").isNullOrBlank()) {
    includeBuild("../../..") {
        dependencySubstitution {
            substitute(module("io.github.likhithsj:kmatch")).using(project(":"))
        }
    }
}
