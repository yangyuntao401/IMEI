plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.immersion.learn"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.immersion.learn"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    buildFeatures { compose = true; buildConfig = true }
    androidResources { noCompress += "onnx" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/model"))
}

val prepareModel by tasks.registering(Sync::class) {
    val modelDir = rootProject.file(".tools/giga/sherpa-onnx-streaming-zipformer-en-2023-06-21")
    from(modelDir) {
        include("encoder-epoch-99-avg-1.int8.onnx")
        rename { "encoder.onnx" }
    }
    from(modelDir) {
        include("decoder-epoch-99-avg-1.onnx")
        rename { "decoder.onnx" }
    }
    from(modelDir) {
        include("joiner-epoch-99-avg-1.int8.onnx")
        rename { "joiner.onnx" }
    }
    from(modelDir) { include("tokens.txt") }
    val punctuationDir = rootProject.file(".tools/punctuation/sherpa-onnx-online-punct-en-2024-08-06")
    from(punctuationDir) { include("model.int8.onnx"); rename { "punctuation.onnx" } }
    from(punctuationDir) { include("bpe.vocab"); rename { "punctuation-bpe.vocab" } }
    from(rootProject.file(".tools/sherpa-speaker.onnx")) { rename { "speaker.onnx" } }
    into(layout.buildDirectory.dir("generated/model"))
    doFirst {
        check(modelDir.resolve("tokens.txt").isFile) { "Run scripts/setup.ps1 to obtain the model." }
        check(punctuationDir.resolve("model.int8.onnx").isFile && punctuationDir.resolve("bpe.vocab").isFile) {
            "Run scripts/setup.ps1 to obtain the punctuation model."
        }
        check(rootProject.file(".tools/sherpa-speaker.onnx").isFile) { "Run scripts/setup.ps1 to obtain the speaker model." }
    }
}
tasks.named("preBuild").configure { dependsOn(prepareModel) }

dependencies {
    implementation(files(rootProject.file(".tools/sherpa.aar")))
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.media3:media3-exoplayer:1.6.1")
    implementation("androidx.media3:media3-ui:1.6.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.1")
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("androidx.room:room-runtime:2.7.1")
    implementation("androidx.room:room-ktx:2.7.1")
    ksp("androidx.room:room-compiler:2.7.1")
    testImplementation("junit:junit:4.13.2")
}

tasks.register("runtimeDependencyInventory") {
    val runtime = configurations.getByName("debugRuntimeClasspath")
    val output = layout.buildDirectory.file("reports/dependencies/runtime-coordinates.txt")
    inputs.files(runtime)
    outputs.file(output)
    doLast {
        val file = output.get().asFile
        file.parentFile.mkdirs()
        file.writeText(runtime.resolvedConfiguration.resolvedArtifacts
            .map { it.moduleVersion.id.toString() }.distinct().sorted().joinToString("\n", postfix = "\n"))
    }
}
