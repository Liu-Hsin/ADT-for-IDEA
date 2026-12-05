package com.adt4idea.tree

import com.adt4idea.client.AdtNode
import com.adt4idea.client.AdtRestClient
import com.adt4idea.client.NodeStructureParser
import com.adt4idea.config.AdtSettings
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.treeStructure.SimpleTree
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreePath

class AbtRepositoryToolWindowFactory : ToolWindowFactory {

    private val log = Logger.getInstance("ADT4IDEA")

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val root = DefaultMutableTreeNode("ABAP Repository")
        val tree = SimpleTree(DefaultTreeModel(root))
        val pkgField = JBTextField("\$TMP", 14)

        // icons per object type
        fun iconFor(n: AdtNode) = when (n.objectType.uppercase().substringBefore('/')) {
            "DEVC" -> AllIcons.Nodes.UpLevel
            "CLAS" -> AllIcons.Nodes.Class
            "INTF" -> AllIcons.Nodes.Interface
            "PROG" -> AllIcons.Nodes.Module
            "FUGR", "FUNC" -> AllIcons.Nodes.Function
            "TABL", "VIEW" -> AllIcons.Nodes.DataTables
            "DTEL" -> AllIcons.Nodes.Property
            else -> AllIcons.Nodes.EmptyNode
        }

        // render each node with its object-type icon (iconFor was previously dead code)
        tree.cellRenderer = object : javax.swing.tree.DefaultTreeCellRenderer() {
            override fun getTreeCellRendererComponent(
                tree: javax.swing.JTree?, value: Any?, sel: Boolean, expanded: Boolean,
                leaf: Boolean, row: Int, hasFocus: Boolean
            ): java.awt.Component {
                val c = super.getTreeCellRendererComponent(tree, value, sel, expanded, leaf, row, hasFocus)
                val entry = (value as? DefaultMutableTreeNode)?.userObject as? NodeEntry
                if (entry != null) {
                    icon = iconFor(entry.node)
                    // plain strings (root, "(empty package)", "⚠ ..." rows) keep the default icon
                }
                return c
            }
        }

        /** Load children of a package node in background, attach to [parentNode]. */
        fun loadChildren(parentNode: DefaultMutableTreeNode, pkg: String, parentType: String, onDone: () -> Unit = {}) {
            val dest = AdtSettings.instance.active() ?: run {
                Messages.showInfoMessage(project, "No ABAP destination configured.\nSettings → Tools → ABAP Destinations (ADT)", "ADT4IDEA")
                onDone()
                return
            }
            ApplicationManager.getApplication().executeOnPooledThread {
                try {
                    val nodes = NodeStructureParser.parse(AdtRestClient(dest).packageNodes(pkg, parentType)).nodes
                    ApplicationManager.getApplication().invokeLater {
                        parentNode.removeAllChildren()
                        // toTreeNode() attaches category children and seeds placeholders for
                        // unloaded sub-packages at every depth (see companion object)
                        nodes.forEach { parentNode.add(toTreeNode(it)) }
                        if (nodes.isEmpty()) parentNode.add(DefaultMutableTreeNode("(empty package)"))
                        (tree.model as DefaultTreeModel).reload(parentNode)
                        // only auto-expand the node that was just loaded; expanding here would
                        // re-fire treeWillExpand for freshly added placeholders
                        if (!isPlaceholder(parentNode)) tree.expandPath(TreePath(parentNode.path))
                        onDone()
                    }
                } catch (ex: Throwable) {
                    log.warn("packageNodes failed", ex)
                    ApplicationManager.getApplication().invokeLater {
                        parentNode.add(DefaultMutableTreeNode("⚠ ${ex.message ?: ex.toString()}"))
                        (tree.model as DefaultTreeModel).reload(parentNode)
                        onDone()
                    }
                }
            }
        }

        /** Lazily expand real sub-packages; category nodes already carry their children. */
        tree.addTreeWillExpandListener(object : javax.swing.event.TreeWillExpandListener {
            override fun treeWillExpand(ev: javax.swing.event.TreeExpansionEvent) {
                val node = ev.path.lastPathComponent as? DefaultMutableTreeNode ?: return
                val entry = node.userObject as? NodeEntry ?: return
                val n = entry.node
                // only real sub-packages (DEVC/K with a URI) need another HTTP round-trip;
                // category placeholders were already populated from the parent's response.
                // The placeholder child is what makes the node expandable in the first place —
                // loadChildren() clears it and puts real data in its place.
                if (n.isSubPackage && isPlaceholder(node)) {
                    loadChildren(node, n.displayName, n.objectType)
                }
            }
            override fun treeWillCollapse(ev: javax.swing.event.TreeExpansionEvent) {}
        })

        // double-click a non-package object → fetch source into a read-only editor
        tree.addMouseListener(object : java.awt.event.MouseAdapter() {
            override fun mouseClicked(e: java.awt.event.MouseEvent) {
                if (e.clickCount != 2) return
                val path = tree.getPathForLocation(e.x, e.y) ?: return
                val entry = (path.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? NodeEntry ?: return
                val n = entry.node
                if (n.isPackage || n.uri.isBlank()) return
                val dest = AdtSettings.instance.active() ?: return
                ApplicationManager.getApplication().executeOnPooledThread {
                    try {
                        val src = AdtRestClient(dest).source(n.uri)
                        ApplicationManager.getApplication().invokeLater {
                            showSource(project, n, src)
                        }
                    } catch (ex: Throwable) {
                        log.warn("source fetch failed", ex)
                        ApplicationManager.getApplication().invokeLater {
                            Messages.showErrorDialog(
                                project,
                                ex.message?.replace(Regex("<[^>]*>"), " ") ?: ex.toString(),
                                "ADT4IDEA — 打开源码失败"
                            )
                        }
                    }
                }
            }
        })

        val refresh = object : AnAction("Refresh", "Load package contents", AllIcons.Actions.Refresh) {
            override fun actionPerformed(e: AnActionEvent) {
                val pkg = pkgField.text.trim().ifBlank { "\$TMP" }
                root.removeAllChildren()
                val pkgNode = DefaultMutableTreeNode(NodeEntry(AdtNode("DEVC/K", pkg, pkg, "", true, "")))
                root.add(pkgNode)
                (tree.model as DefaultTreeModel).reload()
                loadChildren(pkgNode, pkg, "DEVC/K")
            }
        }

        val toolbarPanel = javax.swing.JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 6, 2)).apply {
            add(ActionManager.getInstance()
                .createActionToolbar("Adt4IdeaToolbar", DefaultActionGroup(refresh), true).component)
            add(javax.swing.JLabel("Package:"))
            add(pkgField)
        }

        val panel = SimpleToolWindowPanel(true).apply {
            setToolbar(toolbarPanel)
            setContent(JBScrollPane(tree))
        }
        toolWindow.component.add(panel)
    }

    private fun showSource(project: Project, node: AdtNode, src: String) {
        val name = node.objectName.ifBlank { node.techName }
        val vf = com.intellij.testFramework.LightVirtualFile(name, com.intellij.openapi.fileTypes.PlainTextFileType.INSTANCE, src)
        com.intellij.openapi.fileEditor.FileEditorManager.getInstance(project)
            .openFile(vf, true)
    }

    /** Wrapper so tree nodes can hold an AdtNode with nice toString(). */
    class NodeEntry(val node: AdtNode) {
        override fun toString(): String =
            node.displayName + (if (node.description.isNotBlank()) " — ${node.description}" else "")
    }

    companion object {
        /** Stand-in child that makes an unloaded sub-package render as expandable. */
        private const val PLACEHOLDER = "⏳ 加载中…"

        /** True when [node] still holds the placeholder child instead of real data. */
        private fun isPlaceholder(node: DefaultMutableTreeNode): Boolean {
            if (node.childCount != 1) return false
            val only = node.getChildAt(0) as? DefaultMutableTreeNode ?: return false
            return only.userObject == PLACEHOLDER
        }

        /**
         * Builds a tree node for [n].
         *
         * Nodes that already carry children (category placeholders) get them attached
         * directly, so expanding needs no extra HTTP round-trip. An unloaded real
         * sub-package gets a placeholder child instead — without one Swing renders it as
         * a leaf with no expand arrow, and treeWillExpand would never fire for it.
         *
         * Recursive on purpose: sub-packages can sit at any depth (e.g. under the
         * "本地包" category), and every level needs the placeholder.
         */
        private fun toTreeNode(n: AdtNode): DefaultMutableTreeNode {
            val node = DefaultMutableTreeNode(NodeEntry(n))
            if (n.children.isNotEmpty()) {
                n.children.forEach { node.add(toTreeNode(it)) }
            } else if (n.expandable && n.isSubPackage) {
                node.add(DefaultMutableTreeNode(PLACEHOLDER))
            }
            return node
        }
    }
}
