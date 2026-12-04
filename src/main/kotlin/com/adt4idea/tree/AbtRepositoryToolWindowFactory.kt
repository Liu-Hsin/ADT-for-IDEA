package com.adt4idea.tree

import com.adt4idea.client.AdtRestClient
import com.adt4idea.config.AdtSettings
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.treeStructure.SimpleTree
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel

/**
 * Phase 1: ABAP Repository tool window.
 * Loads a package's node structure from ADT REST and shows it as a tree.
 * XML parsing is deferred (shows raw node count first); next step: parse
 * <asx:values><TREE_NODE> entries like abap-adt-api does.
 */
class AbtRepositoryToolWindowFactory : ToolWindowFactory {

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val root = DefaultMutableTreeNode("ABAP Repository")
        val tree = SimpleTree(DefaultTreeModel(root))

        val refresh = object : AnAction("Refresh", "Load active destination package nodes", AllIcons.Actions.Refresh) {
            override fun actionPerformed(e: AnActionEvent) {
                val dest = AdtSettings.instance.active()
                if (dest == null) {
                    Messages.showInfoMessage(project, "No ABAP destination configured.\nSettings → Tools → ABAP Destinations (ADT)", "ADT4IDEA")
                    return
                }
                try {
                    val client = AdtRestClient(dest)
                    val xml = client.packageNodes()
                    root.removeAllChildren()
                    root.add(DefaultMutableTreeNode(dest.name))
                    root.add(DefaultMutableTreeNode("nodestructure OK (${xml.length} bytes) — XML 解析下一步实现"))
                    (tree.model as DefaultTreeModel).reload()
                } catch (ex: Throwable) {
                    com.intellij.openapi.diagnostic.Logger.getInstance("ADT4IDEA")
                        .error("refresh failed", ex)
                    val sw = java.io.StringWriter()
                    ex.printStackTrace(java.io.PrintWriter(sw))
                    val msg = buildString {
                        append(ex.toString())
                        append("\n\n--- stack (top 12) ---\n")
                        append(sw.toString().lineSequence().take(12).joinToString("\n"))
                    }
                    Messages.showErrorDialog(project, msg, "ADT4IDEA 连接失败")
                }
            }
        }

        val actionToolbar = ActionManager.getInstance()
            .createActionToolbar("Adt4IdeaToolbar", DefaultActionGroup(refresh), true).apply {
                targetComponent = toolWindow.component
            }

        val toolbar = SimpleToolWindowPanel(true).apply {
            setToolbar(actionToolbar.component)
            setContent(JBScrollPane(tree))
        }
        toolWindow.component.add(toolbar)
    }
}
