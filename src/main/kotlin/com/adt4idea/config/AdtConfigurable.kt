package com.adt4idea.config

import com.intellij.openapi.options.Configurable
import javax.swing.*

class AdtConfigurable : Configurable {

    private val panel = AdtSettingsPanel()

    override fun getDisplayName() = "ABAP Destinations (ADT)"
    override fun createComponent(): JComponent = panel.root
    override fun isModified(): Boolean = panel.isModified(AdtSettings.instance.state.destinations)
    override fun apply() {
        AdtSettings.instance.state.destinations = panel.collect()
        if (AdtSettings.instance.state.activeDestination.isBlank() &&
            AdtSettings.instance.state.destinations.isNotEmpty()
        ) {
            AdtSettings.instance.state.activeDestination = AdtSettings.instance.state.destinations.first().name
        }
    }

    /** Minimal single-destination form (PoC). */
    class AdtSettingsPanel {
        val name = JTextField(20)
        val url = JTextField(30)
        val client = JTextField(4)
        val user = JTextField(20)
        val password = JPasswordField(20)

        val root: JComponent get() = form()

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
            p.add(row("URL:", url))
            p.add(row("Client:", client))
            p.add(row("User:", user))
            p.add(row("Password:", password))
            return p
        }

        fun isModified(current: MutableList<AdtDestination>): Boolean {
            val d = current.firstOrNull() ?: return name.text.isNotBlank()
            return d.name != name.text || d.url != url.text || d.client != client.text ||
                    d.user != user.text || password.password.isNotEmpty()
        }

        fun collect(): MutableList<AdtDestination> {
            val d = AdtDestination(
                name = name.text, url = url.text, client = client.text, user = user.text
            )
            // Password goes into PasswordSafe, never into the settings XML
            AdtSettings.savePassword(d.name, password.password.fold("") { acc, c -> acc + c })
            return mutableListOf(d)
        }
    }
}
