package com.adt4idea.config

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.ui.Messages
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.net.URI
import java.net.URISyntaxException
import javax.swing.*

class AdtConfigurable : Configurable {

    private val log = Logger.getInstance(AdtConfigurable::class.java)

    private val listModel = DefaultListModel<AdtDestination>()
    private val destList = JList(listModel)
    private val detail = DetailPanel()

    /** Passwords typed but not yet applied, keyed by destination name. */
    private val pendingPasswords = mutableMapOf<String, String>()

    private var dirty = false
    private fun markDirty() { dirty = true }

    override fun getDisplayName() = "ABAP Destinations (ADT)"

    override fun createComponent(): JComponent {
        listModel.clear()
        AdtSettings.instance.state.destinations.forEach { listModel.addElement(it) }
        dirty = false

        // ---- left: vertical toolbar + list (like Run/Debug config dialog) ----
        val addBtn = JButton("+"); addBtn.toolTipText = "Add destination"
        val delBtn = JButton("−"); delBtn.toolTipText = "Remove selected"
        val toolbar = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            add(addBtn); add(delBtn)
        }
        destList.selectionMode = ListSelectionModel.SINGLE_SELECTION
        destList.cellRenderer = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(
                list: JList<*>, value: Any?, index: Int, selected: Boolean, focused: Boolean
            ) = super.getListCellRendererComponent(list, value, index, selected, focused).apply {
                text = (value as? AdtDestination)?.name?.ifBlank { "<unnamed>" } ?: ""
            }
        }
        val listScroll = JScrollPane(destList).apply { preferredSize = Dimension(200, 220) }
        val leftPanel = JPanel(BorderLayout(0, 4)).apply {
            add(toolbar, BorderLayout.NORTH)
            add(listScroll, BorderLayout.CENTER)
        }

        // ---- right: detail (name first) + test ----
        val testBtn = JButton("Test Connection")
        val rightPanel = JPanel(BorderLayout(0, 8)).apply {
            add(detail.component, BorderLayout.CENTER)
            add(testBtn, BorderLayout.SOUTH)
        }

        val root = JPanel(BorderLayout(12, 0)).apply {
            border = JBUI.Borders.empty(8)
            add(leftPanel, BorderLayout.WEST)
            add(rightPanel, BorderLayout.CENTER)
        }

        // ---- behavior ----
        var loadedIdx = -1

        /** Save form into the model entry currently loaded. */
        fun commitDetail() {
            val idx = loadedIdx
            if (idx < 0 || idx >= listModel.size) return
            val edited = detail.currentDestination() ?: return
            if (detail.passwordChanged()) pendingPasswords[edited.name] = detail.passwordText()
            listModel[idx] = edited
        }

        fun loadDetail(idx: Int) {
            if (idx < 0 || idx >= listModel.size) { detail.clear(); loadedIdx = -1; return }
            val d = listModel[idx]
            detail.load(d, AdtSettings.getPassword(d.name).isNotEmpty())
            loadedIdx = idx
        }

        destList.addListSelectionListener { ev ->
            if (!ev.valueIsAdjusting) {
                commitDetail()                      // save what was on screen
                loadDetail(destList.selectedIndex)  // show the new one
            }
        }

        // name field drives the list display live
        detail.onNameChange { newName ->
            val idx = loadedIdx
            if (idx in 0 until listModel.size) {
                listModel[idx] = listModel[idx].copy(name = newName.trim())
            }
        }

        addBtn.addActionListener {
            commitDetail()
            listModel.addElement(AdtDestination())   // blank entry; the name is user's job
            val idx = listModel.size - 1
            destList.selectedIndex = idx
            loadDetail(idx)
            detail.focusName()
            markDirty()
        }
        delBtn.addActionListener {
            val idx = destList.selectedIndex
            if (idx >= 0) {
                pendingPasswords.remove(listModel[idx].name)
                listModel.remove(idx)
                loadedIdx = -1
                markDirty()
            }
        }
        detail.addChangeListener { markDirty() }

        testBtn.addActionListener {
            val d = detail.currentDestination() ?: run {
                Messages.showWarningDialog(root, "Name/URL 不能为空，无法测试。", "ADT4IDEA")
                return@addActionListener
            }
            val pwd = detail.passwordText().ifEmpty { pendingPasswords[d.name] ?: AdtSettings.getPassword(d.name) }
            testBtn.isEnabled = false
            testBtn.text = "Testing..."
            Thread {
                val result = try {
                    val client = com.adt4idea.client.AdtRestClient(d, pwdOverride = pwd)
                    val xml = client.discovery()
                    "✅ Connection OK — discovery returned ${xml.length} bytes"
                } catch (ex: Exception) {
                    "❌ ${ex.message ?: ex.toString()}"
                }
                SwingUtilities.invokeLater {
                    testBtn.isEnabled = true
                    testBtn.text = "Test Connection"
                    Messages.showInfoMessage(root, result, "ADT4IDEA — Test: ${d.name}")
                }
            }.start()
        }

        if (listModel.isEmpty) detail.clear() else destList.selectedIndex = 0
        return root
    }

    override fun isModified(): Boolean = dirty

    override fun apply() {
        // commit what's on screen, then drop never-filled entries
        val selected = destList.selectedIndex
        if (selected >= 0) {
            val edited = detail.currentDestination()
            if (edited != null) {
                if (detail.passwordChanged()) pendingPasswords[edited.name] = detail.passwordText()
                listModel[selected] = edited
            }
        }
        val list = (0 until listModel.size).map { listModel[it] }
            .filter { it.url.isNotBlank() }
            .toMutableList()
        for (d in list) {
            try {
                val uri = URI(d.url)
                if (uri.scheme !in listOf("http", "https")) {
                    Messages.showWarningDialog(
                        detail.component,
                        "URL 需要以 http:// 或 https:// 开头（${d.name}）。\n当前值：${d.url}",
                        "ADT4IDEA"
                    )
                    return
                }
            } catch (e: URISyntaxException) {
                Messages.showWarningDialog(detail.component, "URL 无效（${d.name}）：${e.message}", "ADT4IDEA")
                return
            }
        }
        AdtSettings.instance.state.destinations = list
        if (list.isNotEmpty() && AdtSettings.instance.state.activeDestination !in list.map { it.name }) {
            AdtSettings.instance.state.activeDestination = list.first().name
        }
        pendingPasswords.forEach { (name, pwd) -> if (name.isNotBlank()) AdtSettings.savePassword(name, pwd) }
        pendingPasswords.clear()
        dirty = false
        log.info("Saved ${list.size} ADT destination(s): ${list.map { it.name }}")
    }

    override fun reset() {
        listModel.clear()
        AdtSettings.instance.state.destinations.forEach { listModel.addElement(it) }
        pendingPasswords.clear()
        dirty = false
        if (listModel.isEmpty) detail.clear() else destList.selectedIndex = 0
    }

    /** Detail form: name first (user-defined), like the Run/Debug configuration dialog. */
    class DetailPanel {
        val name = JTextField(22)
        val url = JTextField(30)
        val client = JTextField(6)
        val user = JTextField(20)
        val password = JPasswordField(20)
        private val listeners = mutableListOf<() -> Unit>()
        private val nameListeners = mutableListOf<(String) -> Unit>()

        fun addChangeListener(l: () -> Unit) { listeners.add(l) }
        fun onNameChange(l: (String) -> Unit) { nameListeners.add(l) }
        fun focusName() { name.requestFocusInWindow() }

        val component: JComponent by lazy {
            val g = JPanel(GridBagLayout())
            val c = GridBagConstraints()
            c.insets = JBUI.insets(4)
            c.anchor = GridBagConstraints.WEST
            fun row(y: Int, label: String, comp: JComponent) {
                c.gridx = 0; c.gridy = y; c.weightx = 0.0; c.fill = GridBagConstraints.NONE
                g.add(JLabel(label), c)
                c.gridx = 1; c.weightx = 1.0; c.fill = GridBagConstraints.HORIZONTAL
                g.add(comp, c)
            }
            row(0, "名称(N):", name)
            row(1, "URL (e.g. https://host:8000):", url)
            row(2, "Client:", client)
            row(3, "User:", user)
            row(4, "Password:", password)

            fun watch(comp: JTextField, l: () -> Unit) =
                comp.document.addDocumentListener(object : javax.swing.event.DocumentListener {
                    override fun insertUpdate(e: javax.swing.event.DocumentEvent) = l()
                    override fun removeUpdate(e: javax.swing.event.DocumentEvent) = l()
                    override fun changedUpdate(e: javax.swing.event.DocumentEvent) = l()
                })

            watch(name) { nameListeners.forEach { it(name.text) } }
            watch(url) { listeners.forEach { it() } }
            watch(client) { listeners.forEach { it() } }
            watch(user) { listeners.forEach { it() } }
            watch(password) { listeners.forEach { it() } }
            g
        }

        fun load(d: AdtDestination, pwdPresent: Boolean) {
            name.text = d.name
            url.text = d.url
            client.text = d.client
            user.text = d.user
            password.text = if (pwdPresent) "        (stored)" else ""
        }

        fun clear() { name.text = ""; url.text = ""; client.text = ""; user.text = ""; password.text = "" }

        fun passwordChanged(): Boolean = password.password.isNotEmpty()

        fun passwordText(): String = password.password.fold("") { acc, c -> acc + c }

        fun currentDestination(): AdtDestination? {
            if (name.text.isBlank() || url.text.isBlank()) return null
            return AdtDestination(
                name = name.text.trim(), url = url.text.trim(),
                client = client.text.trim(), user = user.text.trim()
            )
        }
    }
}
