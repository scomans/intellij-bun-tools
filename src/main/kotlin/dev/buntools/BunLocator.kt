package dev.buntools

import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.VirtualFile
import java.io.File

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
