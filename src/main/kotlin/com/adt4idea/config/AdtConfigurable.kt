package com.adt4idea.config

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.ui.Messages
import java.net.URI
import java.net.URISyntaxException
import javax.swing.*

class AdtConfigurable : Configurable {

    private val log = Logger.getInstance(AdtConfigurable::class.java)
    private val panel = AdtSettingsPanel()

    override fun getDisplayName() = "ABAP Destinations (ADT)"

    override fun createComponent(): JComponent {
        panel.loadFrom(AdtSettings.instance.state.destinations)   // 打开设置页时回填
        return panel.root
    }

    override fun isModified(): Boolean =
        panel.isModified(AdtSettings.instance.state.destinations)

    override fun apply() {
        val list = panel.collect()
        if (list.isEmpty()) {
            Messages.showWarningDialog(panel.root, "Name 不能为空，未保存。", "ADT4IDEA")
            return
        }
        val d = list.first()
        try { URI(d.url) } catch (e: URISyntaxException) {
            Messages.showWarningDialog(panel.root, "URL 无效：${e.message}", "ADT4IDEA")
            return
        }
        AdtSettings.instance.state.destinations = list
        AdtSettings.instance.state.activeDestination = d.name
        log.info("Saved ADT destination: name=${d.name}, url=${d.url}, client=${d.client}, user=${d.user}")
    }

    override fun reset() = panel.loadFrom(AdtSettings.instance.state.destinations)

    /** Minimal single-destination form (PoC). */
    class AdtSettingsPanel {
        val name = JTextField(20)
        val url = JTextField(30)
        val client = JTextField(4)
        val user = JTextField(20)
        val password = JPasswordField(20)

        val root: JComponent by lazy { form() }

        private fun form(): JComponent {
            val p = JPanel()
            p.layout = BoxLayout(p, BoxLayout.Y_AXIS)
            fun row(label: String, comp: JComponent): JComponent {
                val r = JPanel()
                r.add(JLabel(label))
                r.add(comp)
                return r
            }
            p.add(row("Name:", name))
            p.add(row("URL (e.g. https://host:8000):", url))
            p.add(row("Client:", client))
            p.add(row("User:", user))
            p.add(row("Password:", password))
            return p
        }

        fun loadFrom(current: MutableList<AdtDestination>) {
            val d = current.firstOrNull() ?: return
            name.text = d.name
            url.text = d.url
            client.text = d.client
            user.text = d.user
            // 不回填密码明文（在 PasswordSafe 里），提示已存储即可
            password.text = if (AdtSettings.getPassword(d.name).isNotEmpty()) "        (stored)" else ""
        }

        fun isModified(current: MutableList<AdtDestination>): Boolean {
            val d = current.firstOrNull() ?: return name.text.isNotBlank()
            val typed = password.password
            return d.name != name.text || d.url != url.text || d.client != client.text ||
                    d.user != user.text || typed.isNotEmpty()
        }

        fun collect(): MutableList<AdtDestination> {
            if (name.text.isBlank()) return mutableListOf()
            val d = AdtDestination(
                name = name.text.trim(), url = url.text.trim(), client = client.text.trim(), user = user.text.trim()
            )
            // Password goes into PasswordSafe, never into the settings XML
            val typed = password.password
            if (typed.isNotEmpty()) {
                AdtSettings.savePassword(d.name, typed.fold("") { acc, c -> acc + c })
            }
            return mutableListOf(d)
        }
    }
}
