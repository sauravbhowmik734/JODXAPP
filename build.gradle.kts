// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    // kotlin.android removed: AGP 9 compiles Kotlin built-in and rejects the KGP plugin.
    alias(libs.plugins.kotlin.compose) apply false
}

tasks.register<BumpVersionTask>("bumpVersion") {
    group = "versioning"
    description = "Moves the build to the next version (1.10 -> 1.11) and logs it in VERSION.md."
}
