import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

// maven.pustka.sh, where the loader, Tongs, the installer and the example mod are published: -SNAPSHOT
// versions go to snapshots, others to releases. Publishing takes a Reposilite token with write access, as
// the Gradle properties pustkaUsername and pustkaPassword, or else as the server with id "pustka" in
// Maven's ~/.m2/settings.xml. Applied by loader, tongs, installer and example-mod after maven-publish.

/** A server's username and password from Maven's settings, if it lists one with this id in plain text. */
fun mavenServer(id: String): Pair<String, String>? {
    val settings = File(System.getProperty("user.home"), ".m2/settings.xml")
    if (!settings.isFile) {
        return null
    }
    val servers = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(settings).getElementsByTagName("server")
    for (i in 0 until servers.length) {
        val server = servers.item(i) as Element
        fun text(tag: String) = server.getElementsByTagName(tag).item(0)?.textContent?.trim()
        if (text("id") != id) {
            continue
        }
        val username = text("username")
        val password = text("password")
        if (username == null || password == null) {
            return null
        }
        if (password.startsWith("{") && password.endsWith("}")) {
            logger.warn("The $id server's password in ${settings} is encrypted, which Gradle can't read; " +
                    "set the Gradle properties ${id}Username and ${id}Password instead")
            return null
        }
        return username to password
    }
    return null
}

configure<PublishingExtension> {
    // Quench and Tongs are under the Apache License 2.0, as LICENSE at the repository's root says
    publications.withType<MavenPublication>().configureEach {
        pom {
            licenses {
                license {
                    name = "Apache-2.0"
                    url = "https://www.apache.org/licenses/LICENSE-2.0"
                }
            }
        }
    }
    repositories {
        maven {
            name = "pustka"
            url = uri("https://maven.pustka.sh/" + if (version.toString().endsWith("-SNAPSHOT")) "snapshots" else "releases")
            val fromMaven = if (providers.gradleProperty("pustkaUsername").isPresent) null else mavenServer("pustka")
            if (fromMaven != null) {
                credentials {
                    username = fromMaven.first
                    password = fromMaven.second
                }
            } else {
                // From the Gradle properties; publishing says which are missing
                credentials(PasswordCredentials::class)
            }
        }
    }
}
