package dev.buntools

import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.VirtualFile
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Path

object BunLocator {

    /**
     * Resolves the bun executable: the configured path, then PATH, then the
     * default install locations. The IDE's PATH often differs from the shell's
     * (e.g. macOS apps launched from the Dock), hence the fallbacks.
     * Returns null when no usable binary is found.
     */
    fun resolve(): String? {
        val configured = BunToolsSettings.getInstance().state.bunPath.trim()
        if (configured.isNotEmpty()) {
            return configured.takeIf { File(it).isFile }
        }

        PathEnvironmentVariableUtil.findInPath("bun")?.let { return it.absolutePath }

        val exeName = if (SystemInfo.isWindows) "bun.exe" else "bun"
        val roots = listOfNotNull(
            System.getenv("BUN_INSTALL"),
            System.getProperty("user.home")?.let { "$it${File.separator}.bun" },
        )
        for (root in roots) {
            val candidate = File(root, "bin${File.separator}$exeName")
            if (candidate.isFile) return candidate.absolutePath
        }
        if (!SystemInfo.isWindows) {
            for (p in listOf("/opt/homebrew/bin/bun", "/usr/local/bin/bun")) {
                if (File(p).isFile) return p
            }
        }
        return null
    }

    /**
     * Directory bun runs in for [file], or null when Bun Tools must stay out of the way.
     * bun reads bunfig.toml from its working directory (searching upwards from there), not per
     * file, so the directory chosen here decides which config applies. With nested bunfig.toml
     * files the nearest one above the file wins; configs are not merged.
     */
    fun resolveWorkDir(file: VirtualFile, project: Project?): String? {
        val s = BunToolsSettings.getInstance().state
        return when (s.mode) {
            BunToolsSettings.Mode.DISABLED -> null
            BunToolsSettings.Mode.AUTOMATIC -> findBunfigDir(file)?.path
            BunToolsSettings.Mode.MANUAL -> manualWorkDir(file, project, s)
        }
    }

    private fun manualWorkDir(file: VirtualFile, project: Project?, s: BunToolsSettings.State): String? {
        val configured = s.configFile.trim()
        if (configured.isNotEmpty()) {
            // bunfig.toml is only read from the working directory, so run in the config's directory.
            val parent = File(configured).absoluteFile.parentFile ?: return null
            return parent.path.takeIf { parent.isDirectory }
        }
        val patterns = s.workingDirectories.split(';').map { it.trim() }.filter { it.isNotEmpty() }
        if (patterns.isNotEmpty()) return matchWorkingDirectory(file, project?.basePath, patterns)
        return findBunfigDir(file)?.path ?: project?.basePath ?: file.parent?.path
    }

    /** Deepest ancestor of [file] that matches one of the directory paths or globs, or null. */
    private fun matchWorkingDirectory(file: VirtualFile, base: String?, patterns: List<String>): String? {
        val matchers = patterns.mapNotNull { p ->
            val absolute = if (base == null || File(p).isAbsolute) p else "$base/$p"
            runCatching {
                FileSystems.getDefault().getPathMatcher("glob:" + absolute.replace('\\', '/').trimEnd('/'))
            }.getOrNull()
        }
        var dir: VirtualFile? = if (file.isDirectory) file else file.parent
        while (dir != null) {
            val current: VirtualFile = dir
            val path = runCatching { Path.of(current.path) }.getOrNull()
            if (path != null && matchers.any { it.matches(path) }) return current.path
            dir = current.parent
        }
        return null
    }

    /** Nearest ancestor directory (starting at the file's own directory) containing bunfig.toml. */
    fun findBunfigDir(file: VirtualFile): VirtualFile? {
        var dir: VirtualFile? = if (file.isDirectory) file else file.parent
        while (dir != null) {
            if (dir.findChild("bunfig.toml") != null) return dir
            dir = dir.parent
        }
        return null
    }
}
