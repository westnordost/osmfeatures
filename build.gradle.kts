plugins {
    id("org.jetbrains.kotlin.multiplatform") version "2.5.0"
    id("com.android.kotlin.multiplatform.library") version "9.5.3"
    id("com.vanniktech.maven.publish") version "0.37.0"
    id("org.jetbrains.dokka") version "2.3.1"
}

group = "de.westnordost"
version = "9.0.0"

kotlin {
    jvm()

    android {
        namespace = "de.westnordost.osmfeatures"
        compileSdk = 37
        minSdk = 21

        withHostTest {}
    }

    iosSimulatorArm64()
    iosArm64()

    applyDefaultHierarchyTemplate()

    sourceSets {
        commonMain {
            dependencies {
                // multiplatform file access
                api("org.jetbrains.kotlinx:kotlinx-io-core:0.8.0")
                // parsing the preset.json
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json-io:1.13.0")
                // for stripping diacritics correctly
                implementation("com.doist.x:normalize:1.4.0")
            }
        }
        commonTest {
            dependencies {
                implementation(kotlin("test"))
                // we are pulling some current preset json from the iD preset repo to see if parsing
                // does at least not crash and return something
                implementation("io.ktor:ktor-client-core:3.6.2")
                implementation("io.ktor:ktor-client-cio:3.6.2")
                // ktor-client is a suspending API, so we need coroutines too
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
            }
        }
    }
}

dokka {
    moduleName.set("osmfeatures")
    dokkaSourceSets {
        configureEach {
            sourceLink {
                remoteUrl("https://github.com/westnordost/osmfeatures/tree/v${project.version}/")
                localDirectory = rootDir
            }
        }
    }
}

mavenPublishing {
    publishToMavenCentral()

    signAllPublications()

    coordinates(group.toString(), rootProject.name, version.toString())
    
    pom {
        name = "osmfeatures"
        description = "Kotlin multiplatform library to translate OSM tags to and from localized names."
        url = "https://github.com/westnordost/osmfeatures"
        licenses {
            license {
                name = "The Apache License, Version 2.0"
                url = "https://raw.githubusercontent.com/westnordost/osmfeatures/master/LICENSE"
            }
        }
        issueManagement {
            system = "GitHub"
            url = "https://github.com/westnordost/osmfeatures/issues"
        }
        scm {
            connection = "https://github.com/westnordost/osmfeatures.git"
            url = "https://github.com/westnordost/osmfeatures"
            developerConnection = connection
        }
        developers {
            developer {
                id = "westnordost"
                name = "Tobias Zwick"
                email = "osm@westnordost.de"
            }
        }
    }
}
