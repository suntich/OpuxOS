plugins {
    id("org.jetbrains.kotlin.jvm")
}

kotlin { jvmToolchain(21) }
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin.compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)

sourceSets {
    named("main") {
        java.setSrcDirs(listOf("src"))
        kotlin.setSrcDirs(listOf("src"))
    }
    named("test") {
        kotlin.setSrcDirs(listOf("test"))
    }
}

val sdk = rootProject.extra["opalDeskAndroidSdkDir"] as String
val androidJar = listOf("android-37.2", "android-37").map { file("$sdk/platforms/$it/android.jar") }.first { it.isFile }
val r8Jar = file("$sdk/build-tools/37.0.0/lib/d8.jar")
val hostJar = rootProject.project(":bridge").layout.buildDirectory.file("plugins/host/plugin-host-classpath.jar")
val labRuntime by configurations.creating

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation(files(hostJar).builtBy(":bridge:pluginHostClasspath"))
    testCompileOnly(files(androidJar))
    compileOnly(files(hostJar).builtBy(":bridge:pluginHostClasspath"))
    compileOnly(files(androidJar))
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
    add(labRuntime.name, "org.bouncycastle:bcprov-jdk18on:1.78.1")
    add(labRuntime.name, "org.jetbrains.kotlin:kotlin-stdlib:2.4.20")
}

val pluginJar = tasks.named<Jar>("jar")
val dexDir = layout.buildDirectory.dir("lab/dex")
tasks.register<JavaExec>("dexAirPlayLab") {
    dependsOn(pluginJar, ":bridge:pluginHostClasspath")
    classpath = files(r8Jar)
    mainClass.set("com.android.tools.r8.R8")
    inputs.files(pluginJar.flatMap { it.archiveFile }, hostJar, androidJar, labRuntime, file("lab/r8-rules.pro"))
    outputs.file(dexDir.map { it.file("classes.dex") })
    doFirst {
        val dir = dexDir.get().asFile
        dir.mkdirs()
        args(
            listOf(
                "--release", "--min-api", "30",
                "--lib", androidJar.absolutePath,
                "--lib", hostJar.get().asFile.absolutePath,
                "--pg-conf", file("lab/r8-rules.pro").absolutePath,
                "--output", dir.absolutePath,
                pluginJar.get().archiveFile.get().asFile.absolutePath,
            ) + labRuntime.files.map { it.absolutePath }.sorted(),
        )
    }
    doLast {
        val dex = dexDir.get().asFile.listFiles()?.filter { it.extension == "dex" }.orEmpty()
        check(dex.size == 1 && dex[0].name == "classes.dex" && dex[0].length() in 113..2097152) {
            "AirPlay DEX must fit existing 2 MiB payload limit"
        }
        println("AirPlay experimental DEX: ${dex[0].length()} bytes (unsigned, not installable)")
    }
}
