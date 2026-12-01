plugins {
    id("com.android.application") version "8.7.3" apply false
    // 2.2.x: a transitive dependency ships kotlin-stdlib 2.2.21, whose metadata
    // a 2.0 compiler cannot read ("binary version of its metadata is 2.2.0").
    id("org.jetbrains.kotlin.android") version "2.2.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21" apply false
}

subprojects {
    // PipePipe pins an older nanojson commit than Brave needs; the older one lacks
    // JsonArray.streamAsJsonObjects(), which fails at runtime only when the third
    // tier runs. Force one version everywhere, as the reference does.
    configurations.all {
        resolutionStrategy {
            force("com.github.TeamNewPipe:nanojson:c7a6c1c08d16b6d5ecded34758e6415e07be2166")
            force("org.jetbrains.kotlin:kotlin-stdlib:2.2.21")
            force("org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.2.21")
        }
    }
}
