import org.gradle.api.DefaultTask
import org.gradle.api.tasks.TaskAction
import java.time.LocalDate

/**
 * The one piece of code that moves JODX to its next build version. Run it for
 * EVERY update, whether or not anyone asked for a version change:
 *
 *     ./gradlew bumpVersion -Pnote="what changed in this build"
 *
 * It always goes one step forward on the minor number: 1.9 -> 1.10 -> 1.11 ->
 * 1.12 ... (never 1.10 -> 2.0 unless -Pmajor is passed). versionCode goes up
 * by 1 too, so every APK installs over the previous one as an update. The
 * build is logged in VERSION.md.
 */
abstract class BumpVersionTask : DefaultTask() {

    @TaskAction
    fun bump() {
        val root = project.rootDir
        val gradleFile = root.resolve("app/build.gradle.kts")
        val logFile = root.resolve("VERSION.md")
        val note = (project.findProperty("note") as String?)?.trim().orEmpty().ifEmpty { "Update" }
        val major = project.hasProperty("major")

        var text = gradleFile.readText()
        val codeMatch = Regex("""versionCode\s*=\s*(\d+)""").find(text)
            ?: error("versionCode not found in app/build.gradle.kts")
        val nameMatch = Regex("""versionName\s*=\s*"(\d+)\.(\d+)"""").find(text)
            ?: error("versionName not found in app/build.gradle.kts")

        val code = codeMatch.groupValues[1].toInt() + 1
        var maj = nameMatch.groupValues[1].toInt()
        var minor = nameMatch.groupValues[2].toInt()
        if (major) { maj += 1; minor = 0 } else { minor += 1 }
        val name = "$maj.$minor"

        text = text.replaceFirst(codeMatch.value, "versionCode = $code")
        text = text.replaceFirst(nameMatch.value, "versionName = \"$name\"")
        gradleFile.writeText(text)

        var log = if (logFile.exists()) logFile.readText() else ""
        if (!log.contains("| Version |")) log = HEADER
        if (!log.endsWith("\n")) log += "\n"
        log += "| $name | $code | ${LocalDate.now()} | $note |\n"
        logFile.writeText(log)

        println("Version is now $name (versionCode $code)")
    }

    private companion object {
        const val HEADER = "# JODX build versions\n\n" +
            "Every update moves one step forward: 1.9 -> 1.10 -> 1.11 -> 1.12 ...\n" +
            "Run `./gradlew bumpVersion -Pnote=\"note\"` for every update. It edits\n" +
            "`versionCode` and `versionName` in `app/build.gradle.kts` and adds a row\n" +
            "below. Never edit the numbers by hand and never skip a step.\n\n" +
            "| Version | versionCode | Date | What changed |\n" +
            "|---|---|---|---|\n"
    }
}
