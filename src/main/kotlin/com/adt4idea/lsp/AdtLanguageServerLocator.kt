package com.adt4idea.lsp

import java.nio.file.Path

/**
 * Phase 3 groundwork: locate and launch SAP's ABAP Language Server
 * (the adt-lsc Equinox runtime shipped with SAPSE.adt-vscode) as an
 * external process speaking standard LSP over stdio — the same way the
 * official VS Code extension does. We do not modify or embed SAP code.
 */
object AdtLanguageServerLocator {

    /** Candidate install locations of adt-lsc(.exe) inside a VS Code extensions dir. */
    fun candidates(home: Path): List<Path> {
        val extRoot = home.resolve(".vscode/extensions")
        val osDir = when {
            System.getProperty("os.name").contains("Windows") -> "win32/win32/x86_64"
            System.getProperty("os.name").contains("Mac") -> "macosx/cocoa/aarch64/Adt-ls.app/Contents/MacOS"
            else -> "linux/gtk/x86_64"
        }
        val exe = if (System.getProperty("os.name").contains("Windows")) "adt-lsc.exe" else "adt-ls"
        val glob = extRoot.toFile().listFiles { f -> f.name.startsWith("sapse.adt-vscode-") }
            ?.map { it.toPath().resolve("extension/adt-ls/$osDir/$exe") }
            ?.filter { java.nio.file.Files.exists(it) }
            ?: emptyList()
        return glob
    }

    fun commandFor(serverExe: Path, workspaceData: Path): List<String> = listOf(
        serverExe.toString(),
        "-consoleLog", "-nosplash", "--launcher.suppressErrors",
        "-data", workspaceData.toString()
    )
}
