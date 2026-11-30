// Fails when :ui can see :protocol. Compile classpaths are the contract; runtime is printed only,
// because :protocol reaches the runtime graph through :domain by design.
gradle.projectsEvaluated {
    rootProject.subprojects.firstOrNull { it.path == ":ui" }?.let { ui ->
        ui.tasks.register("dependencyGate") {
            doLast {
                val compile = listOf("debugCompileClasspath", "releaseCompileClasspath")
                val runtime = listOf("debugRuntimeClasspath", "releaseRuntimeClasspath")
                fun leaks(configuration: String): List<String> = try {
                    ui.configurations.getByName(configuration).incoming.resolutionResult.allComponents
                        .mapNotNull { it.id.displayName }
                        .filter { it.contains(":protocol") }
                } catch (error: Exception) {
                    throw GradleException("UI_PROTOCOL_LEAK unresolved ${configuration}: ${error.message}", error)
                }
                compile.forEach { name ->
                    val found = leaks(name)
                    if (found.isNotEmpty()) {
                        throw GradleException("UI_PROTOCOL_LEAK config=$name paths=$found")
                    }
                }
                runtime.forEach { name ->
                    if (leaks(name).isNotEmpty()) println("UI_PROTOCOL_RUNTIME config=$name (allowed through :domain)")
                }
                println("UI_PROTOCOL_CLEAN compile=[${compile.joinToString()}]")
            }
        }
    }
}
