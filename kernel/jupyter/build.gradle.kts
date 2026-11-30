import org.gradle.api.Task
import org.gradle.api.file.DuplicatesStrategy
import org.gradle.api.tasks.compile.JavaCompile

plugins { `java-library`; `maven-publish` }
group = "tech.kayys.javaland"
version = "0.1.0-SNAPSHOT"
java { toolchain { languageVersion.set(JavaLanguageVersion.of(25)) } }
repositories { mavenCentral(); mavenLocal() }

val fatJarRuntime = configurations.create("fatJarRuntime") {
    isCanBeConsumed = false
    isCanBeResolved = true
    extendsFrom(configurations.getByName("implementation"), configurations.getByName("runtimeOnly"))
}
dependencies {
    implementation(project(":runtime:execution"))
    implementation(project(":kernel:api"))
    implementation(project(":protocol:jupyter"))
    implementation(project(":transport:jupyter-zmq"))
    // Transitional launcher/dispatch bridge; migration is intentionally separate.
    implementation("org.dflib.jjava:jjava:1.0-a4")
    // ML framework libraries are optional runtime extensions, not kernel prerequisites.
    testImplementation("org.junit.jupiter:junit-jupiter:5.12.2")
    testImplementation("org.zeromq:jeromq:0.6.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.12.2")
}
tasks.test { useJUnitPlatform(); jvmArgs("--add-opens=jdk.jshell/jdk.jshell=ALL-UNNAMED") }
tasks.jar {
    archiveBaseName.set("javaland-kernel")
    manifest { attributes("Main-Class" to "tech.kayys.javaland.kernel.jupyter.KernelLauncher",
        "Automatic-Module-Name" to "tech.kayys.javaland.jupyter.kernel") }
}
val fatJar = tasks.register<Jar>("fatJar") {
    group = "build"
    description = "Assemble a runnable standalone Javaland Jupyter kernel jar."
    archiveBaseName.set("javaland-kernel"); archiveClassifier.set("")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest { attributes("Main-Class" to "tech.kayys.javaland.kernel.jupyter.KernelLauncher",
        "Automatic-Module-Name" to "tech.kayys.javaland.jupyter.kernel") }
    from(sourceSets.main.get().output)
    dependsOn(fatJarRuntime.buildDependencies)
    from({ fatJarRuntime.filter { it.name.endsWith(".jar") }.map { zipTree(it) } })
}

val nativeFatJar = tasks.register<Jar>("nativeFatJar") {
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
    dependsOn(fatJarRuntime.buildDependencies)
    from({
        fatJarRuntime
            .filter { it.name.endsWith(".jar") }
            .map { zipTree(it) }
    })
}

tasks.assemble { dependsOn(fatJar, nativeFatJar) }
publishing {
    publications { create<MavenPublication>("mavenJava") { from(components["java"]) } }
    repositories { mavenLocal() }
}


tasks.register("debugCompileJavaDependencies") {
    doLast {
        val compileTask = tasks.named<JavaCompile>("compileJava").get()
        val visited = mutableSetOf<String>()
        fun inspect(task: Task, depth: Int) {
            val prefix = "  ".repeat(depth)
            if (!visited.add(task.path)) {
                println(prefix + task.path + " (already visited)")
                return
            }
            task.taskDependencies.getDependencies(task).forEach { dependency ->
                println(prefix + task.path + " -> " + dependency.path)
                inspect(dependency, depth + 1)
            }
        }
        inspect(compileTask, 0)
    }
}
