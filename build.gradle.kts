plugins {
    id("com.android.application") version "8.9.2" apply false
    id("org.jetbrains.kotlin.android") version "2.1.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20" apply false
    id("com.google.devtools.ksp") version "2.1.20-1.0.32" apply false
}

tasks.register("buildDependencyInventory") {
    val classpath = buildscript.configurations.getByName("classpath")
    val output = layout.buildDirectory.file("reports/dependencies/build-coordinates.txt")
    inputs.files(classpath)
    outputs.file(output)
    doLast {
        val file = output.get().asFile
        file.parentFile.mkdirs()
        file.writeText(classpath.resolvedConfiguration.resolvedArtifacts
            .map { it.moduleVersion.id.toString() }.distinct().sorted().joinToString("\n", postfix = "\n"))
    }
}
