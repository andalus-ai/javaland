import org.gradle.api.file.DuplicatesStrategy

plugins { `java-library`; `maven-publish` }
group = "tech.kayys.javaland"
version = "0.1.0-SNAPSHOT"
java { toolchain { languageVersion.set(JavaLanguageVersion.of(25)) } }
repositories { mavenCentral(); mavenLocal() }
dependencies {
    implementation(project(":runtime:execution"))
    implementation(project(":protocol:jupyter"))
    implementation(project(":transport:jupyter-zmq"))
    // Transitional launcher/dispatch bridge; migration is intentionally separate.
    implementation("org.dflib.jjava:jjava:1.0-a4")
    // ML framework libraries are optional runtime extensions, not kernel prerequisites.
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.zeromq:jeromq:0.6.0")
    testImplementation("tech.kayys.aljabr:aljabr-tensor:0.1.0-SNAPSHOT")
    testImplementation("tech.kayys.aljabr:aljabr-core:0.1.0-SNAPSHOT")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
tasks.test { useJUnitPlatform(); jvmArgs("--add-opens=jdk.jshell/jdk.jshell=ALL-UNNAMED") }
tasks.jar {
    archiveBaseName.set("javaland-kernel")
    manifest { attributes("Main-Class" to "tech.kayys.javaland.kernel.jupyter.KernelLauncher",
        "Automatic-Module-Name" to "tech.kayys.javaland.jupyter.kernel") }
}
val fatJar by tasks.registering(Jar::class) {
    group = "build"
    description = "Assemble a runnable standalone Javaland Jupyter kernel jar."
    archiveBaseName.set("javaland-kernel"); archiveClassifier.set("")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest { attributes("Main-Class" to "tech.kayys.javaland.kernel.jupyter.KernelLauncher",
        "Automatic-Module-Name" to "tech.kayys.javaland.jupyter.kernel") }
    from(sourceSets.main.get().output)
    dependsOn(configurations.runtimeClasspath)
    from({ configurations.runtimeClasspath.get().filter { it.name.endsWith(".jar") }.map { zipTree(it) } })
}

val nativeFatJar by tasks.registering(Jar::class) {
    group = "build"
    description = "Assemble a standalone jar using JavaLand's native Jupyter protocol launcher."
    archiveBaseName.set("javaland-kernel")
    archiveClassifier.set("native")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest {
        attributes(
            "Main-Class" to "tech.kayys.javaland.kernel.jupyter.NativeJupyterKernelLauncher",
            "Automatic-Module-Name" to "tech.kayys.javaland.jupyter.kernel"
        )
    }
    from(sourceSets.main.get().output)
    dependsOn(configurations.runtimeClasspath)
    from({
        configurations.runtimeClasspath.get()
            .filter { it.name.endsWith(".jar") }
            .map { zipTree(it) }
    })
}

tasks.assemble { dependsOn(fatJar, nativeFatJar) }
publishing {
    publications { create<MavenPublication>("mavenJava") { from(components["java"]) } }
    repositories { mavenLocal() }
}
