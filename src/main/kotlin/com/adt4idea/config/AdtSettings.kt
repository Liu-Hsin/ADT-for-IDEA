package com.adt4idea.config

import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.Credentials
import com.intellij.credentialStore.generateServiceName
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.components.*
import com.intellij.util.xmlb.XmlSerializerUtil

data class AdtDestination(
    var name: String = "",
    var url: String = "",          // e.g. https://host:8000  (ADT entry: /sap/bc/adt)
    var client: String = "",       // SAP client, e.g. 100
    var user: String = ""
    // NOTE: password is never persisted here — it lives in PasswordSafe (OS credential vault)
)

@State(name = "Adt4IdeaSettings", storages = [Storage("adt4idea.xml")])
class AdtSettings : PersistentStateComponent<AdtSettings.State> {

    class State {
        var destinations: MutableList<AdtDestination> = mutableListOf()
        var activeDestination: String = ""
    }

    private var myState = State()

    override fun getState(): State = myState
    override fun loadState(state: State) = XmlSerializerUtil.copyBean(state, myState)

    fun active(): AdtDestination? = myState.destinations.firstOrNull { it.name == myState.activeDestination }

    companion object {
        val instance: AdtSettings by lazy { service<AdtSettings>() }

        private fun attributes(destName: String): CredentialAttributes =
            CredentialAttributes(generateServiceName("ADT4IDEA", destName))

        /** Save password into the encrypted PasswordSafe (not into config XML). */
        fun savePassword(destName: String, password: String) {
            if (destName.isBlank()) return
            PasswordSafe.instance.set(attributes(destName), Credentials(destName, password))
        }

        /** Read password from PasswordSafe; empty if absent. */
        fun getPassword(destName: String): String =
            if (destName.isBlank()) ""
            else PasswordSafe.instance.get(attributes(destName))?.getPasswordAsString() ?: ""
    }
}
