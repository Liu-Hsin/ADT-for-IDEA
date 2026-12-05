package com.adt4idea.client

import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.Node

data class AdtNode(
    val objectType: String,     // full type incl. subtype: DEVC/K, DEVC/XH, CLAS, PROG...
    val objectName: String,
    val techName: String,
    val uri: String,            // ADT object URI (relative, e.g. /oo/classes/ZCL_FOO)
    val expandable: Boolean,
    val description: String,
    val typeLabel: String = "", // OBJECT_TYPE_LABEL from the OBJECT_TYPES section (category nodes)
    val nodeId: String = "",    // NODE_ID — only category placeholders carry one
    val children: List<AdtNode> = emptyList()
) {
    /**
     * Category placeholder emitted by SAP inside TREE_CONTENT (e.g. DEVC/OC = "类").
     * Identified by a non-empty NODE_ID plus an empty URI — real objects never carry a NODE_ID.
     */
    val isCategory: Boolean get() = nodeId.isNotBlank() && uri.isBlank()

    val isPackage: Boolean get() = objectType.startsWith("DEVC")

    /** Real sub-packages (DEVC/K with a URI). Category placeholders are excluded. */
    val isSubPackage: Boolean get() =
        !isCategory && objectType.equals("DEVC/K", ignoreCase = true)

    /**
     * Best display name.
     * - category placeholders: the OBJECT_TYPE_LABEL ("类", "数据库表", "本地包"...)
     * - local sub-packages: OBJECT_NAME is "$TMP" for all of them — the unique name is
     *   TECH_NAME or the last URI segment (URL-encoded lowercase), e.g. /packages/%24tmp2.
     */
    val displayName: String
        get() = when {
            isCategory -> typeLabel.ifBlank { objectType }
            isSubPackage -> {
                val fromTech = techName.takeIf { it.isNotBlank() && it != objectName }
                val fromUri = uri.substringAfterLast('/').let {
                    java.net.URLDecoder.decode(it, "UTF-8")
                }.takeIf { it.isNotBlank() && it != objectName && it != "/" }?.uppercase()
                fromTech ?: fromUri ?: objectName
            }
            else -> objectName.ifBlank { techName }
        }
}

data class NodeStructure(
    val nodes: List<AdtNode>,
    val typeLabels: Map<String, String>
)

/**
 * Parses the ABAP XML (asx:abap) response of POST /sap/bc/adt/repository/nodestructure.
 * Format mirror of abap-adt-api's parsePackageResponse (nodeContents.ts).
 *
 * SAP returns a FLAT list of nodes — categories and their objects are siblings, and
 * PARENT_NAME is always empty. The hierarchy is recovered from the OBJECT_TYPES section:
 *
 *   TREE_CONTENT holds category placeholders (NODE_ID non-empty, OBJECT_URI empty) and
 *   real objects (NODE_ID empty, OBJECT_URI set) mixed together.
 *
 *   OBJECT_TYPES lists every object type with its own NODE_ID, and a category placeholder
 *   is paired with the real type whose NODE_ID is exactly one higher:
 *
 *       DEVC/OC  NODE_ID=000018  ->  CLAS/OC  NODE_ID=000019
 *       DEVC/P   NODE_ID=000024  ->  PROG/P   NODE_ID=000025
 *       DEVC/DT  NODE_ID=000008  ->  TABL/DT  NODE_ID=000009
 *
 *   DEVC/K ("本地包") has no +1 partner: its children are the real sub-packages, which
 *   are recognisable by OBJECT_TYPE == "DEVC/K" with a non-empty URI.
 */
object NodeStructureParser {

    private val log = com.intellij.openapi.diagnostic.Logger.getInstance("ADT4IDEA")

    /**
     * XML parser with external entity resolution disabled (CWE-611).
     * The response comes from a self-configured SAP host, so the risk is low,
     * but a hardened parser costs nothing and keeps the plugin out of security scans.
     */
    private fun newSafeDocumentBuilder(): javax.xml.parsers.DocumentBuilder {
        val f = DocumentBuilderFactory.newInstance()
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        f.setFeature("http://xml.org/sax/features/external-general-entities", false)
        f.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        f.isXIncludeAware = false
        f.isExpandEntityReferences = false
        return f.newDocumentBuilder()
    }

    /**
     * Text of a DIRECT child element only. getElementsByTagName would search all
     * descendants, which silently picks up nested values — keep this scoped.
     */
    private fun childText(el: Element, tag: String): String {
        val kids = el.childNodes
        for (i in 0 until kids.length) {
            val n = kids.item(i)
            if (n.nodeType == Node.ELEMENT_NODE && n.nodeName == tag) {
                return n.textContent?.trim() ?: ""
            }
        }
        return ""
    }

    /** "000018" -> "000019"; returns "" when the id is not numeric. */
    private fun nextNodeId(id: String): String {
        val raw = id.trim()
        val n = raw.toIntOrNull() ?: return ""
        return (n + 1).toString().padStart(raw.length, '0')
    }

    fun parse(xml: String): NodeStructure {
        if (xml.isBlank()) return NodeStructure(emptyList(), emptyMap())
        // raw response only at debug level — every package expansion would otherwise
        // dump 1500 chars into idea.log
        log.debug("nodestructure raw (first 1500 chars):\n${xml.take(1500)}")
        val doc = newSafeDocumentBuilder().parse(xml.byteInputStream())

        // ---- OBJECT_TYPES: type -> NODE_ID / label ----
        val labels = mutableMapOf<String, String>()
        val typeNodeIds = mutableMapOf<String, String>()
        val nodeIdToType = mutableMapOf<String, String>()
        val typeInfos = doc.getElementsByTagName("SEU_ADT_OBJECT_TYPE_INFO")
        for (i in 0 until typeInfos.length) {
            val el = typeInfos.item(i) as Element
            val type = childText(el, "OBJECT_TYPE")
            if (type.isBlank()) continue
            val nid = childText(el, "NODE_ID")
            labels[type] = childText(el, "OBJECT_TYPE_LABEL")
            if (nid.isNotBlank()) {
                typeNodeIds[type] = nid
                nodeIdToType[nid] = type
            }
        }

        // ---- category type -> real object type, via the NODE_ID + 1 pairing ----
        val realTypeToCategory = mutableMapOf<String, String>()
        for ((catType, catNodeId) in typeNodeIds) {
            if (!catType.startsWith("DEVC/")) continue
            val realType = nodeIdToType[nextNodeId(catNodeId)]
            if (realType != null && !realType.startsWith("DEVC/")) {
                realTypeToCategory[realType] = catType
            }
        }

        // ---- TREE_CONTENT: split placeholders from real objects ----
        val categories = mutableListOf<AdtNode>()          // document order preserved
        val categoryIndex = mutableMapOf<String, Int>()   // category type -> index
        val bucket = mutableMapOf<String, MutableList<AdtNode>>()
        val loose = mutableListOf<AdtNode>()

        val items = doc.getElementsByTagName("SEU_ADT_REPOSITORY_OBJ_NODE")
        for (i in 0 until items.length) {
            val el = items.item(i) as Element
            val type = childText(el, "OBJECT_TYPE")
            val node = AdtNode(
                objectType = type,
                objectName = childText(el, "OBJECT_NAME").ifBlank { childText(el, "TECH_NAME") },
                techName = childText(el, "TECH_NAME"),
                uri = childText(el, "OBJECT_URI").removePrefix("/sap/bc/adt"),
                expandable = childText(el, "EXPANDABLE") == "X",
                description = childText(el, "DESCRIPTION"),
                typeLabel = labels[type] ?: "",
                nodeId = childText(el, "NODE_ID")
            )
            if (node.isCategory) {
                categoryIndex[type] = categories.size
                categories.add(node)
                bucket.getOrPut(type) { mutableListOf() }
                continue
            }
            // real object — file it under its category, or leave it at the top level
            val catType = when {
                node.isSubPackage -> "DEVC/K"
                else -> realTypeToCategory[type]
            }
            if (catType != null) bucket.getOrPut(catType) { mutableListOf() }.add(node)
            else loose.add(node)
        }

        // ---- assemble: categories (with children) first, then unclassified objects ----
        val result = mutableListOf<AdtNode>()
        for (cat in categories) {
            result.add(cat.copy(children = bucket[cat.objectType] ?: emptyList()))
        }
        result.addAll(loose)

        log.debug(
            "nodestructure: ${categories.size} categories, " +
                    "${result.size - categories.size} loose objects"
        )
        return NodeStructure(result, labels)
    }
}
