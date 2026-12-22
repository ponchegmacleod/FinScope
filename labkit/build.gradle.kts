plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
}
kotlin { jvmToolchain(21); compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
dependencies {
    implementation(project(":core"))
    testImplementation("junit:junit:4.13.2")
}
tasks.test { maxHeapSize = "2g" }
tasks.register<JavaExec>("fixtures") {
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("dev.finscope.labkit.FixturesKt")
    args(rootProject.layout.projectDirectory.asFile.absolutePath)
    maxHeapSize = "1g"
}
