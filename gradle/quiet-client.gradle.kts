// Quiet client runs: every client run starts muted (master volume 0), with the narrator off, and skips the
// first-launch accessibility/narrator screen. Shared by the mods in this folder (same file in each repo's
// gradle/); apply it from a build script with
//     apply(from = rootProject.file("gradle/quiet-client.gradle.kts"))
// Before any client run task (a JavaExec named run*, not a server run), `quietClientOptions` patches
// options.txt in that run's game directory: ModDevGradle's `gameDirectory`, Loom's run dir, ForgeGradle's run
// `workingDir`, else the task's working directory (never the bare project dir). Only these keys are touched;
// every other option the user changed is kept.
val quietOptions = mapOf(
	"soundCategory_master" to "0.0",
	"soundCategory_music" to "0.0",
	"soundCategory_record" to "0.0",
	"narrator" to "0",
	"narratorHotkey" to "false",
	"onboardAccessibility" to "false",
)

fun isClientRun(task: Task) =
	task is JavaExec && task.name.startsWith("run") && !task.name.contains("server", ignoreCase = true)

/** Calls a no-arg method by name anywhere in the class hierarchy (Loom's run-dir getters are protected). */
fun callGetter(target: Any, name: String): Any? {
	var type: Class<*>? = target.javaClass
	while (type != null) {
		type.declaredMethods.firstOrNull { it.name == name && it.parameterCount == 0 }?.let {
			it.isAccessible = true
			return it.invoke(target)
		}
		type = type.superclass
	}
	return null
}

/** A File from a String, File, Directory or a Property/Provider of one; relative paths resolve against [base]. */
fun asFile(value: Any?, base: File): File? = when (value) {
	null -> null
	is Provider<*> -> asFile(value.orNull, base)
	is org.gradle.api.file.Directory -> value.asFile
	is File -> value
	is String -> File(value).let { if (it.isAbsolute) it else File(base, value) }
	else -> null
}

/** The run's game directory, or null when it can't be found (then nothing is written). */
fun gameDirectory(task: JavaExec): File? {
	// ModDevGradle: gameDirectory. Loom: internal run dir (a String before 1.17, a Directory after),
	// relative to the project dir.
	for (getter in listOf("getGameDirectory", "getInternalRunDir")) {
		val base = asFile(runCatching { callGetter(task, "getProjectDir") }.getOrNull(), project.projectDir) ?: project.projectDir
		runCatching { asFile(callGetter(task, getter), base) }.getOrNull()?.let { return it }
	}
	// ForgeGradle 7: minecraft.runs.<name>.workingDir
	runCatching {
		val runs = callGetter(project.extensions.getByName("minecraft"), "getRuns") as NamedDomainObjectCollection<*>
		val run = runs.findByName(task.name.removePrefix("run").replaceFirstChar { it.lowercase() })
		if (run != null) asFile(callGetter(run, "getWorkingDir"), project.projectDir)?.let { return it }
	}
	// Plain JavaExec with an explicit working dir; the project dir means "not configured".
	return task.workingDir.takeIf { it.canonicalFile != project.projectDir.canonicalFile }
}

val quietClientOptions = tasks.register("quietClientOptions") {
	group = "other"
	description = "Mutes the game and turns the narrator off in every client run's options.txt."
	doLast {
		tasks.filter(::isClientRun).forEach { task ->
			if (gameDirectory(task as JavaExec) == null) logger.info("quietClientOptions: no game directory found for ${task.path}, skipped")
		}
		tasks.filter(::isClientRun).mapNotNull { gameDirectory(it as JavaExec)?.canonicalFile }.distinct().forEach { dir ->
			dir.mkdirs()
			val file = File(dir, "options.txt")
			val lines = if (file.exists()) file.readLines().toMutableList() else mutableListOf()
			for ((key, value) in quietOptions) {
				val i = lines.indexOfFirst { it.startsWith("$key:") }
				if (i >= 0) lines[i] = "$key:$value" else lines.add("$key:$value")
			}
			file.writeText(lines.joinToString("\n", postfix = "\n"))
			logger.info("quiet client options -> $file")
		}
	}
}

tasks.matching(::isClientRun).configureEach { dependsOn(quietClientOptions) }
