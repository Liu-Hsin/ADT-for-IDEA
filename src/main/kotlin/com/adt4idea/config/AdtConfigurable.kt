package com.adt4idea.config

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.ui.Messages
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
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
        // load
        listModel.clear()
        AdtSettings.instance.state.destinations.forEach { listModel.addElement(it) }
        dirty = false

        // ---- left: list + add/delete ----
        destList.selectionMode = ListSelectionModel.SINGLE_SELECTION
        destList.visibleRowCount = 8
        val listScroll = JScrollPane(destList).apply {
            preferredSize = Dimension(180, 200)
        }
        val addBtn = JButton("+")
        val delBtn = JButton("−")
        val listBtns = JPanel(FlowLayout(FlowLayout.LEFT, 4, 4)).apply {
            add(addBtn); add(delBtn)
        }
        val leftPanel = JPanel(BorderLayout(0, 4)).apply {
            add(JLabel("Destinations"), BorderLayout.NORTH)
            add(listScroll, BorderLayout.CENTER)
            add(listBtns, BorderLayout.SOUTH)
        }

        // ---- right: detail + test button ----
        val rightPanel = JPanel(BorderLayout(0, 8)).apply {
            add(detail.component, BorderLayout.CENTER)
        }

        // ---- root ----
        val root = JPanel(BorderLayout(12, 0)).apply {
            border = JBUI.Borders.empty(8)
            add(leftPanel, BorderLayout.WEST)
            add(rightPanel, BorderLayout.CENTER)
        }

        // ---- wiring ----
        destList.addListSelectionListener { ev ->
            if (!ev.valueIsAdjusting) detail.load(destList.selectedValue ?: return@addListSelectionListener,
                AdtSettings.getPassword(destList.selectedValue?.name ?: "").isNotEmpty())
        }
        addBtn.addActionListener {
            val d = AdtDestination(name = "destination${listModel.size + 1}")
            listModel.addElement(d)
            destList.selectedIndex = listModel.size - 1
            markDirty()
        }
        delBtn.addActionListener {
            val idx = destList.selectedIndex
            if (idx >= 0) {
                val removed = listModel.remove(idx)
                pendingPasswords.remove(removed.name)
                markDirty()
            }
        }
        detail.addChangeListener { markDirty() }

        val testBtn = JButton("Test Connection")
        testBtn.addActionListener {
            // test current detail without saving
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
        rightPanel.add(testBtn, BorderLayout.SOUTH)

        if (listModel.isEmpty) detail.clear() else destList.selectedIndex = 0
        return root
    }

    /** Commit the currently edited detail into the list model. */
    private fun commitDetail() {
        val idx = destList.selectedIndex
        if (idx < 0) return
        val edited = detail.currentDestination() ?: return
        if (detail.passwordChanged()) {
            pendingPasswords[edited.name] = detail.passwordText()
        }
        listModel[idx] = edited
    }

    override fun isModified(): Boolean = dirty

    override fun apply() {
        commitDetail()   // push current detail form into the list model first
        // drop placeholder/empty entries (created via "+" but never filled in)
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
        AdtSettings.instance.state.destinations = list.toMutableList()
        if (AdtSettings.instance.state.destinations.isNotEmpty() &&
            AdtSettings.instance.state.activeDestination !in list.map { it.name }
        ) {
            AdtSettings.instance.state.activeDestination = list.first().name
        }
        pendingPasswords.forEach { (name, pwd) -> AdtSettings.savePassword(name, pwd) }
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

    /** Detail form for the selected destination. */
    class DetailPanel {
        val name = JTextField(22)
        val url = JTextField(30)
        val client = JTextField(6)
        val user = JTextField(20)
        val password = JPasswordField(20)
        private val listeners = mutableListOf<() -> Unit>()

        fun addChangeListener(l: () -> Unit) { listeners.add(l) }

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
            row(0, "Name:", name)
            row(1, "URL (e.g. https://host:8000):", url)
            row(2, "Client:", client)
            row(3, "User:", user)
            row(4, "Password:", password)
            // any edit marks the page dirty
            fun watch(comp: JTextField) = comp.document.addDocumentListener(object : javax.swing.event.DocumentListener {
                override fun insertUpdate(e: javax.swing.event.DocumentEvent) = listeners.forEach { it() }
                override fun removeUpdate(e: javax.swing.event.DocumentEvent) = listeners.forEach { it() }
                override fun changedUpdate(e: javax.swing.event.DocumentEvent) = listeners.forEach { it() }
            })
            watch(name); watch(url); watch(client); watch(user); watch(password)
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
