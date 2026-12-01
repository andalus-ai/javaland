import org.gradle.api.artifacts.repositories.PasswordCredentials
import org.gradle.api.publish.PublishingExtension

allprojects {
    group = "tech.kayys.javaland"
    version = providers.gradleProperty("javalandVersion").getOrElse("0.1.0-SNAPSHOT")
}


// Every JavaLand library module publishes to the repository's GitHub Maven registry.
// Credentials are supplied by the release workflow; local builds remain credential-free.
subprojects {
    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension> {
            repositories {
                maven {
                    name = "GitHubPackages"
                    url = uri("https://maven.pkg.github.com/andalus-ai/javaland")
                    credentials(PasswordCredentials::class) {
                        username = providers.gradleProperty("gpr.user")
                            .orElse(providers.environmentVariable("GITHUB_ACTOR"))
                            .getOrElse("")
                        password = providers.gradleProperty("gpr.key")
                            .orElse(providers.environmentVariable("GITHUB_TOKEN"))
                            .getOrElse("")
                    }
                }
            }
        }
    }
}
