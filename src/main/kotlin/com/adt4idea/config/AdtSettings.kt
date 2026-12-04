package com.adt4idea.config

import com.intellij.openapi.components.*
import com.intellij.util.xmlb.XmlSerializerUtil

data class AdtDestination(
    var name: String = "",
    var url: String = "",          // e.g. https://host:8000  (ADT entry: /sap/bc/adt)
    var client: String = "",       // SAP client, e.g. 100
    var user: String = "",
    var password: String = "",     // NOTE: stored in settings file for PoC only
    var useHttp: Boolean = true    // true: HTTP direct (BTP/private), false: RFC (later)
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
    }
}
