plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

import java.util.Properties

// Release builds are signed with the same key as the debug builds already on the phone, so they
// install as updates and keep all data. The key lives in signing/ (git-ignored); lose it and the
// app can never be updated in place again, so keep a copy somewhere safe.
val signingProps = Properties().apply {
    rootProject.file("signing/keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

// Every commit is a new, higher version, so each build is a valid update of the last.
val commitCount: Int = providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }
    .standardOutput.asText.get().trim().toIntOrNull() ?: 1

android {
    namespace = "app.diurna"
    compileSdk = 37

    lint {
        // app/lint.xml raises the security checks to errors. The baseline holds problems that
        // were there before the gate existed, so only new ones fail; shrink it, never grow it.
        baseline = file("lint-baseline.xml")
    }

    defaultConfig {
        // Kept from the app's first name, Daybook: changing it would make Android treat it as a
        // different app, with none of this one's data. The code package (namespace) is app.diurna.
        applicationId = "app.daybook"
        minSdk = 29
        targetSdk = 36
        versionCode = commitCount
        versionName = "0.$commitCount"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        manifestPlaceholders["appLabel"] = "Diurna"
    }

    signingConfigs {
        create("release") {
            if (signingProps.isNotEmpty()) {
                storeFile = rootProject.file("signing/" + signingProps.getProperty("storeFile"))
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // -Ppreview: a separate app beside the real one (own package, data and Health Connect
            // access), to try unmerged work on a phone. Debug-signed, so it can never update app.daybook.
            if (providers.gradleProperty("preview").isPresent) {
                applicationIdSuffix = ".preview"
                manifestPlaceholders["appLabel"] = "Diurna preview"
            }
        }
        release {
            // Shrinking makes the app much smaller and faster; proguard-rules.pro keeps the parts
            // that are only reached by reflection.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
            // Only the Pixel's CPU type; debug builds keep all of them for the x86 emulator.
            // -PsmokeTest adds x86_64 so scripts/smoke can run the minified build on the emulator.
            ndk {
                abiFilters += listOf("arm64-v8a")
                if (providers.gradleProperty("smokeTest").isPresent) abiFilters += listOf("x86_64")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    packaging {
        // The Anthropic SDK's HTTP dependencies each ship the same license/metadata files.
        resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/INDEX.LIST")
    }
    androidResources {
        // ML Kit object detection bundles a classifier model (1.6 MB) used only with enableClassification(),
        // which PackageDetector never turns on; PackageDetectorTest covers detection without it.
        ignoreAssetsPatterns += "<dir>mlkit_odt_default_classifier"
    }
    sourceSets {
        // Exported Room schemas double as fixtures for migration tests.
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
        getByName("androidTest").assets.srcDir("$projectDir/src/test/resources/barcodes")
        // Package-finder device tests compare ML Kit's boxes with ai-evals/detections.json on the eval photos (test APK only).
        getByName("androidTest").assets.srcDir("$rootDir/ai-evals")
        // AI prompt eval harness (JVM): shares the unit-test classpath, not shipped in the APK.
        // Built-in Kotlin (AGP 9) only compiles .kt files from Kotlin source dirs, not java.srcDir.
        getByName("test") {
            kotlin.srcDir("src/aiEval/java")
        }
    }
}

kotlin {
    jvmToolchain(17)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)

    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.mlkit.barcode.scanning)
    // Bundled on-device object localizer (no download): finds each package in a several-package photo.
    implementation(libs.mlkit.objects)
    implementation(libs.mlkit.text.recognition) // Unbundled Play Services OCR; sideloads download the model when first needed.
    implementation(libs.zxing.core)
    implementation(libs.anthropic.java)
    // Raises the SDK's Jackson (it parses every AI reply) to a release with the security fixes.
    implementation(platform(libs.jackson.bom))
    // Same for the SDK's Apache HttpClient 5 bits (unused for transport; OkHttp is), which have published advisories.
    constraints {
        implementation(libs.httpclient5)
        implementation(libs.httpcore5)
        implementation(libs.httpcore5.h2)
        // Health Connect brings Guava 32.0.0, which has a high advisory (GHSA-xxph-c9ww-hj94).
        implementation(libs.guava)
        // AndroidX brings in 1.7.3, but room-testing's serializers need 1.8+; device tests run on
        // the app's copy, so it has to be raised here (AbstractMethodError in MigrationTest otherwise).
        implementation(libs.kotlinx.serialization.core)
    }
    implementation(libs.androidx.work.runtime.ktx)
    // The home-screen Check-in widget.
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.health.connect.client)
    // Declared so the app and its device tests share one version; otherwise the app gets whatever
    // AndroidX pulls in, and kotlinx-coroutines-test calls methods that version lacks.
    implementation(libs.kotlinx.coroutines.android)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    // Android's built-in org.json is a stub in JVM unit tests.
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.glance.appwidget.testing)
}


// Live AI prompt evals. Reuses estimators/parsers from main; runs on the unit-test classpath.
//   ./gradlew aiEval -Pprovider=grok|claude|ollama|all -Pset=default|full|smoke
afterEvaluate {
    tasks.named<Test>("testDebugUnitTest") {
        // Case JSON lives at repo-root ai-evals/; the harness resolves from here.
        workingDir = rootProject.projectDir
    }

    tasks.register<JavaExec>("aiEval") {
        group = "verification"
        description = "Run AI prompt evals against Grok, Claude, and/or Ollama"
        // The unit-test classpath carries the tasks that build it (AiEvalMain lives in the test
        // source set), so AGP task names aren't hard-coded here: AGP 9.5 dropped processDebugUnitTestJavaRes.
        val testClasspath = tasks.named<Test>("testDebugUnitTest").get().classpath
        dependsOn(testClasspath)
        classpath = testClasspath
        mainClass.set("app.diurna.eval.AiEvalMainKt")
        workingDir = rootProject.projectDir
        systemProperty("root", rootProject.projectDir.absolutePath)
        val providerProp = providers.gradleProperty("provider").orElse("all")
        val setProp = providers.gradleProperty("set").orElse("default")
        val tagProp = providers.gradleProperty("tag")
        val grokModelProp = providers.gradleProperty("grokModel")
        val claudeModelProp = providers.gradleProperty("claudeModel")
        val ollamaModelProp = providers.gradleProperty("ollamaModel")
        val ollamaBaseUrlProp = providers.gradleProperty("ollamaBaseUrl")
        val ollamaTextOnlyProp = providers.gradleProperty("ollamaTextOnly")
        val pipelineProp = providers.gradleProperty("pipeline")
        val outDirProp = providers.gradleProperty("outDir").orElse("ai-evals/out")
        doFirst {
            systemProperty("provider", providerProp.get())
            systemProperty("set", setProp.get())
            systemProperty("outDir", outDirProp.get())
            if (tagProp.isPresent) systemProperty("tag", tagProp.get())
            if (grokModelProp.isPresent) systemProperty("grokModel", grokModelProp.get())
            if (claudeModelProp.isPresent) systemProperty("claudeModel", claudeModelProp.get())
            if (ollamaModelProp.isPresent) systemProperty("ollamaModel", ollamaModelProp.get())
            if (ollamaBaseUrlProp.isPresent) systemProperty("ollamaBaseUrl", ollamaBaseUrlProp.get())
            if (ollamaTextOnlyProp.isPresent) systemProperty("ollamaTextOnly", ollamaTextOnlyProp.get())
            if (pipelineProp.isPresent) systemProperty("pipeline", pipelineProp.get())
            listOf("XAI_API_KEY", "ANTHROPIC_API_KEY", "OLLAMA_BASE_URL", "OLLAMA_MODEL", "OLLAMA_API_KEY").forEach { name ->
                val v = System.getenv(name)
                if (!v.isNullOrBlank()) environment(name, v)
            }
        }
    }
}

// What ships to phones, for scripts/security-gate: every module on the release runtime classpath,
// written in Gradle's lockfile format because OSV-Scanner reads it as is. Build tooling (AGP and
// the plugins) isn't on this classpath, so its advisories don't gate a release.
//   ./gradlew :app:shippedDependencies  →  app/build/security/gradle.lockfile
tasks.register("shippedDependencies") {
    group = "verification"
    description = "Write the release runtime classpath as a gradle.lockfile for the CVE scan"
    val graph = configurations.named("releaseRuntimeClasspath").flatMap { it.incoming.resolutionResult.rootComponent }
    val out = layout.buildDirectory.file("security/gradle.lockfile")
    outputs.file(out)
    outputs.upToDateWhen { false } // the point is a fresh look each time
    doLast {
        val modules = sortedSetOf<String>()
        val seen = mutableSetOf<org.gradle.api.artifacts.result.ResolvedComponentResult>()
        fun walk(c: org.gradle.api.artifacts.result.ResolvedComponentResult) {
            if (!seen.add(c)) return
            (c.id as? org.gradle.api.artifacts.component.ModuleComponentIdentifier)?.let { modules += "${it.group}:${it.module}:${it.version}" }
            c.dependencies.filterIsInstance<org.gradle.api.artifacts.result.ResolvedDependencyResult>().forEach { walk(it.selected) }
        }
        walk(graph.get())
        out.get().asFile.writeText(modules.joinToString("") { "$it=releaseRuntimeClasspath\n" } + "empty=\n")
    }
}
